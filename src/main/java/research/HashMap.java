/*
 * Copyright (c) 1997, 2025, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * This code is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License version 2 only, as
 * published by the Free Software Foundation.  Oracle designates this
 * particular file as subject to the "Classpath" exception as provided
 * by Oracle in the LICENSE file that accompanied this code.
 *
 * This code is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE.  See the GNU General Public License
 * version 2 for more details (a copy is included in the LICENSE file that
 * accompanied this code).
 *
 * You should have received a copy of the GNU General Public License version
 * 2 along with this work; if not, write to the Free Software Foundation,
 * Inc., 51 Franklin St, Fifth Floor, Boston, MA 02110-1301 USA.
 *
 * Please contact Oracle, 500 Oracle Parkway, Redwood Shores, CA 94065 USA
 * or visit www.oracle.com if you need additional information or have any
 * questions.
 */

package research;

import java.io.IOException;
import java.io.InvalidObjectException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.AbstractCollection;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.Arrays;
import java.util.Collection;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.Spliterator;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Drop-in replacement for OpenJDK 25 {@code java.util.HashMap}. Same public contract, same iteration order, no node object per mapping.
 *
 * <h2>Cells</h2>
 * Mappings live in the cells of two arrays: the key and value of cell c are in cells[2c] and cells[2c+1]; its hash and its link to the
 * next cell are in meta. The mappings of a bucket form a chain, as in java.util.HashMap. There are three kinds of table, told apart by
 * meta.length:
 *
 * <h3>Large tables (meta.length > 17)</h3>
 * The first P cells (P = capacity, a power of two) are the <b>home cells</b>: the first mapping of bucket b is always in cell b. So the
 * addresses of the metadata and of the key/value both follow from the hash alone, and the CPU can load them in parallel; java.util.HashMap
 * must load the table slot before it knows where the node is. Further mappings of a bucket are in the <b>overflow cells</b> behind the home
 * cells, which are handed out in sequence. There are fewer overflow than home cells, so P is the highest bit of meta.length.
 * <p>All mappings of a chain have the same low bits of the (spread) hash, namely the number of the bucket. So meta[c] has room for the link there:
 * <pre>
 *   meta[c] = (hash &amp; ~(P-1)) | link      link 0:    empty cell
 *                                          link 1:    last in its chain
 *                                          link P-1:  the bucket is a bin, see below
 *                                          other:     the chain continues in cell P + link - 2
 * </pre>
 * The last two ints of meta are no cells: the first overflow cell never used, and the first of a list of overflow cells that are free
 * again (0 if none; meta of such a cell is the next one).
 * <p>A "bin" is a java.util.HashMap-style list or tree of Nodes, headed by cells[2b]. Bins are used where cells do not work: chains that
 * java.util.HashMap would turn into trees, and buckets that find no overflow cell (load factor above about 1.8, or tables beyond
 * {@link #MAX_CELLS}). TreeNode is java.util.HashMap's code.
 *
 * <h3>Small tables (meta.length 6 to 17): capacity up to 16 and at most 13 mappings</h3>
 * <pre>
 *   meta[0], meta[1]    the index: 4 bits for each of the 16 values of (hash &amp; 15), 0 if the bucket is empty, else 1 + its first cell
 *   meta[2], meta[3]    links: 4 bits for each cell, 0 if it is empty, 1 if it is the last in its chain, else 2 + the next cell
 *   meta[4 + c]         hash of cell c
 * </pre>
 * If the capacity is less than 16, the index bits of a bucket are repeated for all hash values that fall into it, so that lookups need not know the
 * capacity. It is encoded in cells.length = 2 * (number of cells) + s, capacity = 16 >> s. Mappings are in any cells, usually 0 to size - 1.
 * A small table grows by copying; its index stays valid.
 *
 * <h3>Lists (meta.length 2): capacity up to 8, but a load factor that allows more than 13 mappings</h3>
 * Every bucket is a bin; there are no cells. cells.length = 2 * capacity.
 *
 * <h2>Compatibility</h2>
 * Buckets, hash spreading, capacities, thresholds and the order within a bucket are those of java.util.HashMap, hence so is the iteration order.
 */
@SuppressWarnings({"unchecked", "rawtypes"})
public class HashMap<K,V> extends AbstractMap<K,V> implements Map<K,V>, Cloneable, Serializable {

    @java.io.Serial
    private static final long serialVersionUID = 362498820763181265L;

    static final int DEFAULT_INITIAL_CAPACITY = 1 << 4;
    static final int MAXIMUM_CAPACITY = 1 << 30;
    static final float DEFAULT_LOAD_FACTOR = 0.75f;
    static final int TREEIFY_THRESHOLD = 8;
    static final int UNTREEIFY_THRESHOLD = 6;
    static final int MIN_TREEIFY_CAPACITY = 64;

    /** Largest number of home cells: cells[] has two elements per cell, and 1 << 31 is not a valid array length. Bigger maps get longer chains. */
    static final int MAX_CELLS = 1 << 29;
    /** Most mappings in a small table. */
    static final int SMALL_CELLS = 13;
    /** Ints in meta of a small table that are not hashes. */
    static final int SMALL_HEAD = 4;
    /** Largest meta.length of a small table; meta.length of a table of lists. */
    static final int SMALL = SMALL_HEAD + SMALL_CELLS, LISTS = 2;

    /** Number of buckets from which on tables grow by copying blocks, see copyHomes. */
    static final int BLOCKS = 1 << 14;

    /** Special values where a cell is expected: no mapping; the mapping is in a node of a bin. */
    static final int ABSENT = -1, IN_BIN = -2;

    /**
     * Returns x's Class if it is of the form "class C implements
     * Comparable<C>", else null.
     */
    static Class<?> comparableClassFor(Object x) {
        if (x instanceof Comparable) {
            Class<?> c; Type[] ts, as; ParameterizedType p;
            if ((c = x.getClass()) == String.class) // bypass checks
                return c;
            if ((ts = c.getGenericInterfaces()) != null) {
                for (Type t : ts) {
                    if ((t instanceof ParameterizedType) &&
                        ((p = (ParameterizedType) t).getRawType() ==
                         Comparable.class) &&
                        (as = p.getActualTypeArguments()) != null &&
                        as.length == 1 && as[0] == c) // type arg is c
                        return c;
                }
            }
        }
        return null;
    }

    /**
     * Returns k.compareTo(x) if x matches kc (k's screened comparable
     * class), else 0.
     */
    @SuppressWarnings("unchecked") // for cast to Comparable
    static int compareComparables(Class<?> kc, Object k, Object x) {
        return (x == null || x.getClass() != kc ? 0 :
                ((Comparable)k).compareTo(x));
    }

    static final int hash(Object key) {
        int h;
        return (key == null) ? 0 : (h = key.hashCode()) ^ (h >>> 16);
    }

    static final int tableSizeFor(int cap) {
        int n = -1 >>> Integer.numberOfLeadingZeros(cap - 1);
        return (n < 0) ? 1 : (n >= MAXIMUM_CAPACITY) ? MAXIMUM_CAPACITY : n + 1;
    }

    /** Number of home cells of a large table - 1. */
    static int mask(int[] mt) {
        return Integer.MAX_VALUE >>> Integer.numberOfLeadingZeros(mt.length);
    }

    /** Number of buckets of a large table or a table of lists, from its cells. */
    static int buckets(Object[] t) {
        return Integer.highestOneBit(t.length) >> 1;
    }

    /** Overflow cells allocated with p home cells: a bit more than a good hash function needs at load factor 0.75, which is 0.22p on average. */
    static int overflowCells(int p) {
        return (p >> 2) + 3;
    }

    /** First cell of the bucket of h in a small table, or ABSENT. In a table of lists, ABSENT. */
    private static int smallHead(int[] mt, int h) {
        return ((mt[(h >>> 3) & 1] >>> (h << 2)) & 15) - 1; // the shift distance is taken modulo 32
    }

    /** Changes the index of a small table for the bucket of h by this exclusive-or. */
    private static void changeHead(int[] mt, Object[] t, int h, int xor) {
        int s = t.length - ((mt.length - SMALL_HEAD) << 1);
        if (s == 0)
            mt[(h >>> 3) & 1] ^= xor << (h << 2);
        else {
            int x = (xor * REPEAT[s]) << ((h & ((16 >> s) - 1)) << 2);
            mt[0] ^= x;
            mt[1] ^= x;
        }
    }

    private static final int[] REPEAT = {0, 1, 0x10001, 0x1010101, 0x11111111};

    /** Link of a cell in a small table. */
    private static int smallLink(int[] mt, int c) {
        return (mt[2 + (c >>> 3)] >>> (c << 2)) & 15;
    }

    private static void setSmallLink(int[] mt, int c, int link) {
        int i = 2 + (c >>> 3);
        mt[i] = (mt[i] & ~(15 << (c << 2))) | (link << (c << 2));
    }

    /* ---------------- Fields -------------- */

    transient int[] meta;
    transient Object[] cells;
    transient Set<Map.Entry<K,V>> entrySet;
    transient Set<K> keySetView;       //@research (AbstractMap's fields are not accessible outside java.util)
    transient Collection<V> valuesView; //@research
    transient int size;
    transient int modCount;
    /** Same meaning as in java.util.HashMap: next size at which to resize, or the initial capacity while no table is allocated. */
    int threshold;
    /**
     * The load factor; negative as soon as a key was inserted that is not an Integer, see {@link #isEqual}. A boolean field of its own would make every map
     * 8 bytes bigger. So: ask {@link #loadFactor()} for the load factor. (Final in java.util.HashMap; not here, for this reason and for readObject.)
     */
    float loadFactor;

    /* ---------------- Construction -------------- */

    public HashMap(int initialCapacity, float loadFactor) {
        if (initialCapacity < 0)
            throw new IllegalArgumentException("Illegal initial capacity: " + initialCapacity);
        if (initialCapacity > MAXIMUM_CAPACITY)
            initialCapacity = MAXIMUM_CAPACITY;
        if (loadFactor <= 0 || Float.isNaN(loadFactor))
            throw new IllegalArgumentException("Illegal load factor: " + loadFactor);
        this.loadFactor = loadFactor;
        this.threshold = tableSizeFor(initialCapacity);
    }

    public HashMap(int initialCapacity) {
        this(initialCapacity, DEFAULT_LOAD_FACTOR);
    }

    public HashMap() {
        this.loadFactor = DEFAULT_LOAD_FACTOR;
    }

    @SuppressWarnings("this-escape")
    public HashMap(Map<? extends K, ? extends V> m) {
        this.loadFactor = DEFAULT_LOAD_FACTOR;
        putMapEntries(m, true);
    }

    /** unpublished: this map is new and nobody will see it if a key's hashCode throws. */
    final void putMapEntries(Map<? extends K, ? extends V> m, boolean unpublished) {
        int s = m.size();
        if (s > 0) {
            if (meta == null) { // pre-size
                double dt = Math.ceil(s / (double)loadFactor());
                int t = ((dt < (double)MAXIMUM_CAPACITY) ? (int)dt : MAXIMUM_CAPACITY);
                if (t > threshold)
                    threshold = tableSizeFor(t);
                if (unpublished && m.getClass() == HashMap.class) {
                    copy((HashMap<K,V>)m);
                    return;
                }
            } else {
                while (s > threshold && capacity() < MAX_CELLS)
                    resize();
            }
            for (Map.Entry<? extends K, ? extends V> e : m.entrySet()) {
                K key = e.getKey();
                V value = e.getValue();
                putVal(hash(key), key, value, false);
            }
        }
    }

    /**
     * Copies all mappings of o into this new map. Clones the arrays if inserting the mappings one by one would lead to the same table. That is not
     * so if the capacity or load factor differ (for small tables see copyPacked), or if keys have been modified since they were inserted; so like
     * java.util.HashMap, this calls hashCode for every key, once. Bins, chains long enough to become one, and different keys with equal hashes (which
     * may have become equal) are left to the normal way as well.
     */
    private void copy(HashMap<K,V> o) {
        int[] mt = o.meta;
        Object[] t = o.cells;
        int cap = capacity(), checked = 0; // number of mappings whose hash is known to be still valid
        boolean changed = false;           // the hash of the next one is not,
        int newHash = 0;                   // it is now this
        boolean same = o.capacity() == cap && o.loadFactor() == loadFactor;
        if (isPacked(mt) && !same) {
            long done = copyPacked(o, mt, t, cap);
            if (done < 0)
                return;
            checked = (int)(done >>> 33);
            changed = (done >>> 32 & 1) != 0;
            newHash = (int)done;
        }
        else if (mt.length != LISTS && same) {
            search: {
                for (int base = 0; base < cap; base += 64)
                    for (long bits = occupied(mt, base, cap); bits != 0; bits &= bits - 1) {
                        int b = base + Long.numberOfTrailingZeros(bits), first = firstCell(mt, b), n = 0;
                        if (first < 0)
                            break search;
                        for (int c = first; c >= 0; c = nextCell(mt, c)) {
                            int stored = hashAt(mt, c, b);
                            for (int d = first; d != c; d = nextCell(mt, d))
                                if (hashAt(mt, d, b) == stored)
                                    break search;
                            if (++n > TREEIFY_THRESHOLD)
                                break search;
                            if ((newHash = hash(t[c << 1])) != stored) {
                                changed = true;
                                break search;
                            }
                            ++checked;
                        }
                    }
                if (o.meta == mt && o.size == checked) {
                    cells = t.clone();
                    meta = mt.clone();
                    threshold = thresholdFor(cap);
                    size = checked;
                    loadFactor = o.loadFactor;
                    ++modCount;
                    return;
                }
            }
        }
        for (Map.Entry<K,V> e : o.entrySet()) {
            K key = e.getKey();
            int h = --checked >= 0 ? ((CellEntry<K,V>)e).hash : changed ? newHash : hash(key);
            if (checked < 0)
                changed = false;
            putVal(h, key, e.getValue(), false);
        }
    }

    /**
     * copy for a small table, also if the new one has another capacity. Puts the mappings into cells 0, 1, ... in the order of iteration, and collects the
     * index and the links in two longs. Returns -1 if that worked, otherwise what copy has to know: checked << 33 | changed << 32 | newHash.
     * Chains need no check of their length. More than 8 mappings in one bucket of a small table are impossible: a table that may hold 8 without growing
     * is doubled when the 9th comes into the same bucket, and then may hold 16, more than a small table; and if the copy has fewer buckets than the
     * original, it has at most 6 mappings.
     */
    private long copyPacked(HashMap<K,V> o, int[] om, Object[] ot, int cap) {
        int n = o.size, mc = o.modCount, i = 0;
        if (cap > 16 || thresholdFor(cap) >= SMALL_CELLS || n > thresholdFor(cap))
            return 0;
        int s = Integer.numberOfTrailingZeros(16 / cap), len = n <= 4 ? 4 : n <= 7 && s != 0 ? 7 : SMALL_CELLS;
        int[] mt = new int[SMALL_HEAD + len];
        Object[] t = new Object[(len << 1) + s];
        long heads = 0, links = 0;
        for (long order = order(om, 16 >> (ot.length - ((om.length - SMALL_HEAD) << 1))); order != 0 && i < n; order >>>= 4) {
            int c = ((int)order & 15) - 1, h;
            Object k = ot[c << 1];
            long failed = (long)i << 33 | 1L << 32;
            if ((h = hash(k)) != om[SMALL_HEAD + c])
                return failed | (h & 0xFFFFFFFFL);
            t[i << 1] = k;
            t[(i << 1) + 1] = ot[(c << 1) + 1];
            mt[SMALL_HEAD + i] = h;
            int b = (h & (cap - 1)) << 2, last = ((int)(heads >>> b) & 15) - 1;
            if (last < 0)
                heads |= (long)(i + 1) << b;
            else {
                for (int next; ; last = next) {
                    if (mt[SMALL_HEAD + last] == h)
                        return failed | (h & 0xFFFFFFFFL);
                    if ((next = ((int)(links >>> (last << 2)) & 15) - 2) < 0)
                        break;
                }
                links += (long)(i + 1) << (last << 2); // 1, the end, becomes 2 + i
            }
            links |= 1L << (i++ << 2);
        }
        if (i != n || o.modCount != mc || o.meta != om)
            return (long)i << 33;
        mt[0] = s == 0 ? (int)heads : (int)heads * REPEAT[s];
        mt[1] = s == 0 ? (int)(heads >>> 32) : mt[0];
        mt[2] = (int)links;
        mt[3] = (int)(links >>> 32);
        cells = t;
        meta = mt;
        threshold = thresholdFor(cap);
        size = n;
        loadFactor = Math.copySign(loadFactor, o.loadFactor);
        ++modCount;
        return -1;
    }

    private int thresholdFor(int cap) {
        float ft = (float)cap * loadFactor();
        return ft < (float)MAXIMUM_CAPACITY ? (int)ft : Integer.MAX_VALUE;
    }

    /** Length java.util.HashMap's table has or would have. */
    final int capacity() {
        int[] mt = meta;
        if (mt == null)
            return (threshold > 0) ? threshold : DEFAULT_INITIAL_CAPACITY;
        int n = mt.length;
        return n > SMALL ? mask(mt) + 1 : n == LISTS ? cells.length >> 1 : 16 >> (cells.length - ((n - SMALL_HEAD) << 1));
    }

    public int size() { return size; }

    public boolean isEmpty() { return size == 0; }

    /* ---------------- Lookup -------------- */

    public V get(Object key) {
        if (meta == null)
            return null;
        int h = hash(key), c = find(h, key);
        if (c >= 0)
            return (V)cells[(c << 1) + 1];
        return c == ABSENT ? null : binValue(h, key, null);
    }

    /**
     * Cell of the mapping for key, or ABSENT, or IN_BIN if {@link #binNode} must be asked. The table must be allocated.
     * <p>The search for the hash is separate from the comparison of the key, for the JIT compiler: a loop that calls equals makes it keep everything on the
     * stack, and any real call here prevents it from loading the table only once if a program looks up many keys in the same map. The call of findOther does
     * not count, as long as there never were two different keys with the same hash.
     */
    final int find(int h, Object key) {
        int[] mt = meta;
        int c = cellOf(mt, h);
        if (c >= 0) {
            Object k = cells[c << 1];
            if (k != key && !isEqual(k, key))
                return findOther(mt, h, key, c);
        }
        return c;
    }

    /** First cell with this hash, or ABSENT, or IN_BIN. */
    private static int cellOf(int[] mt, int h) {
        int c;
        if (mt.length > SMALL) {
            int mask = mask(mt), m = mt[c = h & mask], link = m & mask;
            if (Integer.compareUnsigned(m ^ h, mask) <= 0) // the high bits are equal; that can also happen for an empty cell and a bin
                return link == 0 ? ABSENT : link == mask ? IN_BIN : c;
            if (link == mask)
                return IN_BIN;
            while (link > 1) {
                m = mt[c = mask + link - 1];
                if (Integer.compareUnsigned(m ^ h, mask) <= 0)
                    return c;
                link = m & mask;
            }
            return ABSENT;
        }
        c = smallHead(mt, h);
        while (c >= 0 && mt[SMALL_HEAD + c] != h)
            c = smallLink(mt, c) - 2;
        return c >= 0 ? c : mt.length == LISTS ? IN_BIN : ABSENT;
    }

    /** Continues find behind cell c, whose key has the same hash but is another one. Gets meta from find: if the field has changed meanwhile, c would not fit. */
    private int findOther(int[] mt, int h, Object key, int c) {
        while ((c = nextCell(mt, c)) >= 0)
            if (hashAt(mt, c, h & mask(mt)) == h) {
                Object k = cells[c << 1];
                if (k == key || isEqual(k, key))
                    return c;
            }
        return ABSENT;
    }

    /**
     * Whether key equals k, the key of a cell with the same hash. The caller has checked k == key before; that keeps this method below the 35 bytes up to
     * which the JIT compiler always inlines. If there are only Integers in this map, the same hash means the same Integer. Then k itself is not needed,
     * which saves what is usually the most expensive access to memory of a lookup in a big map.
     */
    private boolean isEqual(Object k, Object key) {
        return key != null && ((loadFactor > 0 && key instanceof Integer) || key.equals(k));
    }

    /** Must be called before a mapping with a new key is inserted. */
    private void noteKey(Object key) {
        if (!(key instanceof Integer) && loadFactor > 0)
            loadFactor = -loadFactor;
    }

    /** Node of key in the bin at its bucket, or null. Calls equals exactly as often as java.util.HashMap.getNode. */
    final Node<K,V> binNode(int h, Object key) {
        Node<K,V> first = firstNode(cells, h & (buckets(cells) - 1)), e = first;
        if (first instanceof TreeNode) {
            Object k;
            if (first.hash == h && ((k = first.key) == key || (key != null && key.equals(k))))
                return first;
            return first.next == null ? null : ((TreeNode<K,V>)first).getTreeNode(h, key);
        }
        for (; e != null; e = e.next) {
            Object k;
            if (e.hash == h && ((k = e.key) == key || (key != null && key.equals(k))))
                return e;
        }
        return null;
    }

    /** The same as the compute methods and merge do it: they do not look at the first node of a tree separately. */
    private Node<K,V> binNodeForCompute(int h, Object key) {
        return firstNode(cells, h & (buckets(cells) - 1)) instanceof TreeNode<?,?> r ? ((TreeNode<K,V>)r).getTreeNode(h, key) : binNode(h, key);
    }

    private V binValue(int h, Object key, V absent) {
        Node<K,V> e = binNode(h, key);
        return e == null ? absent : e.value;
    }

    public boolean containsKey(Object key) {
        if (meta == null)
            return false;
        int h = hash(key), c = find(h, key);
        return c >= 0 || (c == IN_BIN && binNode(h, key) != null);
    }

    @Override
    public V getOrDefault(Object key, V defaultValue) {
        if (meta == null)
            return defaultValue;
        int h = hash(key), c = find(h, key);
        if (c >= 0)
            return (V)cells[(c << 1) + 1];
        return c == ABSENT ? defaultValue : binValue(h, key, defaultValue);
    }

    /* ---------------- Insertion -------------- */

    public V put(K key, V value) {
        return putVal(hash(key), key, value, false);
    }

    final V putVal(int h, K key, V value, boolean onlyIfAbsent) {
        int[] mt = meta;
        if (mt == null) {
            resize();
            mt = meta;
        }
        if (mt.length <= SMALL)
            return putSmall(h, key, value, onlyIfAbsent);
        Object[] t = cells;
        int mask = mask(mt), c = h & mask, m = mt[c], link = m & mask, n = 0; // n: length of the chain
        if (link != 0) {
            if (link == mask)
                return putInBin(h, key, value, onlyIfAbsent);
            for (;;) {
                if (((m ^ h) & ~mask) == 0) {
                    Object k = t[c << 1];
                    if (k == key || isEqual(k, key))
                        return replaceValue(t, c, value, onlyIfAbsent);
                }
                ++n;
                if (link == 1)
                    break;
                m = mt[c = mask + link - 1];
                link = m & mask;
            }
        }
        noteKey(key);
        ++modCount;
        if (++size > threshold || n >= TREEIFY_THRESHOLD)
            addAndGrow(h, c, n, key, value);
        else if (n == 0)
            set(mt, t, c, (h & ~mask) | 1, key, value);
        else
            append(c, h, key, value);
        return null;
    }

    private V putSmall(int h, K key, V value, boolean onlyIfAbsent) {
        int[] mt = meta;
        Object[] t = cells;
        int c = smallHead(mt, h), last = ABSENT, n = 0;
        while (c >= 0) {
            if (mt[SMALL_HEAD + c] == h) {
                Object k = t[c << 1];
                if (k == key || isEqual(k, key))
                    return replaceValue(t, c, value, onlyIfAbsent);
            }
            ++n;
            last = c;
            c = smallLink(mt, c) - 2;
        }
        if (mt.length == LISTS)
            return putInBin(h, key, value, onlyIfAbsent);
        noteKey(key);
        ++modCount;
        if (++size > threshold || n >= TREEIFY_THRESHOLD)
            addAndGrow(h, last, n, key, value);
        else
            addSmall(h, last, size - 1, key, value);
        return null;
    }

    private static <V> V replaceValue(Object[] t, int c, V value, boolean onlyIfNull) {
        V old = (V)t[(c << 1) + 1];
        if (!onlyIfNull || old == null)
            t[(c << 1) + 1] = value;
        return old;
    }

    /** The end of putVal if the table or the chain, whose length is n, becomes too long. last: last cell of the chain. */
    private void addAndGrow(int h, int last, int n, K key, V value) {
        if (n < TREEIFY_THRESHOLD) {
            // java.util.HashMap inserts and then resizes. Growing first gives the same table and saves moving the new mapping.
            resize();
            add(h, key, value);
            return;
        }
        // The 9th mapping of a chain: java.util.HashMap doubles small tables and turns the chain into a tree in others. If a key's compareTo throws,
        // the mapping is there, but not counted.
        --modCount;
        --size;
        if (meta.length <= SMALL)
            addSmall(h, last, size, key, value);
        else
            append(last, h, key, value);
        treeifyBin(h);
        ++modCount;
        if (++size > threshold)
            resize();
    }

    /** Fills cell c of a large table. The metadata is written last, and lookups read it first: see "Races" in docs/design/03-overflow-cells.md. */
    static void set(int[] mt, Object[] t, int c, int m, Object key, Object value) {
        t[c << 1] = key;
        t[(c << 1) + 1] = value;
        mt[c] = m;
    }

    /** Adds a mapping known to be absent at the end of its bucket. Does not touch size and modCount. */
    private void add(int h, K key, V value) {
        int[] mt = meta;
        Object[] t = cells;
        int n = mt.length;
        if (n > SMALL) {
            int mask = mask(mt), c = h & mask, link = mt[c] & mask;
            if (link == 0) {
                set(mt, t, c, (h & ~mask) | 1, key, value);
                return;
            }
            if (link != mask) {
                while (link != 1)
                    link = mt[c = mask + link - 1] & mask;
                append(c, h, key, value);
                return;
            }
        }
        else if (n != LISTS) {
            int last = ABSENT, used = 0;
            for (int c = smallHead(mt, h); c >= 0; c = nextCell(mt, c))
                last = c;
            while (used < n - SMALL_HEAD && smallLink(mt, used) != 0) // there are no holes yet
                ++used;
            addSmall(h, last, used, key, value);
            return;
        }
        int b = (h & (buckets(t) - 1)) << 1;
        Node<K,V> x = new Node<>(h, key, value, null), e = (Node<K,V>)t[b];
        if (e == null)
            t[b] = x;
        else {
            while (e.next != null)
                e = e.next;
            e.next = x;
        }
    }

    /** Puts a mapping into a small table with n mappings, at the end of its bucket, whose last cell is given (ABSENT if empty). */
    private void addSmall(int h, int last, int n, K key, V value) {
        int c = smallCell(n);
        int[] mt = meta;
        Object[] t = cells;
        t[c << 1] = key;
        t[(c << 1) + 1] = value;
        mt[SMALL_HEAD + c] = h;
        setSmallLink(mt, c, 1);
        if (last >= 0)
            setSmallLink(mt, last, c + 2);
        else
            changeHead(mt, t, h, c + 1);
    }

    /** An empty cell of a small table with n mappings. */
    private int smallCell(int n) {
        int[] mt = meta;
        if (n == mt.length - SMALL_HEAD)
            growSmall();
        else if (smallLink(mt, n) != 0) { // there are holes
            n = 0;
            while (smallLink(mt, n) != 0)
                ++n;
        }
        return n;
    }

    /** More cells for a small table that is full. */
    private void growSmall() {
        int[] om = meta, mt;
        Object[] ot = cells, t;
        if (om.length == SMALL_HEAD + 4 && ot.length == 8) { // the usual case, with constant sizes for the compiler
            mt = new int[SMALL];
            System.arraycopy(om, 0, mt, 0, SMALL_HEAD + 4);
            t = new Object[SMALL_CELLS << 1];
            System.arraycopy(ot, 0, t, 0, 8);
        }
        else {
            int n = om.length - SMALL_HEAD, s = ot.length - (n << 1), nn = (s == 0 || n >= 7) ? SMALL_CELLS : 7;
            mt = new int[SMALL_HEAD + nn];
            System.arraycopy(om, 0, mt, 0, SMALL_HEAD + n);
            t = new Object[(nn << 1) + s];
            System.arraycopy(ot, 0, t, 0, n << 1);
        }
        cells = t;
        meta = mt;
    }

    /** Appends a mapping to the chain with this last cell, in a large table. */
    private void append(int last, int h, K key, V value) {
        int f = overflowCell(), mask = mask(meta);
        if (f != ABSENT) {
            int[] mt = meta;
            set(mt, cells, f, (h & ~mask) | 1, key, value);
            mt[last] = (mt[last] & ~mask) | (f - mask + 1);
        }
        else
            binForChain(h & mask, new Node<>(h, key, value, null));
    }

    /**
     * Takes an overflow cell of a large table; the caller must fill it. ABSENT if there is none left and there cannot be more.
     * May replace the arrays by longer ones, but does not move anything to another cell.
     */
    private int overflowCell() {
        int[] mt = meta;
        int e = mt.length - 1, f = mt[e];
        if (f != 0)
            mt[e] = mt[f];
        else if ((f = mt[e - 1]) != e - 1)
            mt[e - 1] = f + 1;
        else
            return moreOverflowCells();
        return f;
    }

    private int moreOverflowCells() {
        int[] om = meta;
        int p = mask(om) + 1, n = om.length - 2, c = p + Math.min(p - 3, n - p + ((n - p) >> 1));
        if (c == n)
            return ABSENT;
        int[] mt = Arrays.copyOf(om, c + 2);
        mt[c] = n + 1; // mt[n] is for the caller to fill, mt[n + 1] is 0 already: the free list was empty
        cells = Arrays.copyOf(cells, c << 1); // cells before meta, as in allocate
        meta = mt;
        return n;
    }

    /** Empties overflow cell c. */
    private static void release(int[] mt, Object[] t, int c) {
        int e = mt.length - 1;
        set(mt, t, c, mt[e], null, null);
        mt[e] = c;
    }

    /** Inserts at the front of the bucket, as java.util.HashMap's compute methods do. The key must be absent, the bucket no tree. */
    private void addFirst(int h, K key, V value) {
        int[] mt = meta;
        int n; // number of other mappings in the bucket
        if (mt.length > SMALL) {
            int mask = mask(mt), b = h & mask, link = mt[b] & mask;
            if (link == 0) {
                set(mt, cells, b, (h & ~mask) | 1, key, value);
                return;
            }
            n = link == mask ? addFirstInBin(h, key, value) : addFirstLarge(h, key, value);
        }
        else
            n = mt.length == LISTS ? addFirstInBin(h, key, value) : addFirstSmall(h, key, value);
        if (n >= TREEIFY_THRESHOLD - 1)
            treeifyBin(h);
    }

    /** The bucket must not be empty. The old first mapping moves to an overflow cell. */
    private int addFirstLarge(int h, K key, V value) {
        int f = overflowCell(), n = 0;
        int[] mt = meta;
        Object[] t = cells;
        int mask = mask(mt), b = h & mask;
        if (f == ABSENT) {
            binForChain(b, null);
            return addFirstInBin(h, key, value);
        }
        for (int c = b; c >= 0; c = nextCell(mt, c))
            ++n;
        set(mt, t, f, mt[b], t[b << 1], t[(b << 1) + 1]);
        set(mt, t, b, (h & ~mask) | (f - mask + 1), key, value);
        return n;
    }

    private int addFirstSmall(int h, K key, V value) {
        int c = smallCell(size), n = 0;
        int[] mt = meta;
        Object[] t = cells;
        int first = smallHead(mt, h);
        for (int i = first; i >= 0; i = nextCell(mt, i))
            ++n;
        t[c << 1] = key;
        t[(c << 1) + 1] = value;
        mt[SMALL_HEAD + c] = h;
        setSmallLink(mt, c, first + 2);
        changeHead(mt, t, h, (first + 1) ^ (c + 1));
        return n;
    }

    private int addFirstInBin(int h, K key, V value) {
        Object[] t = cells;
        int b = (h & (buckets(t) - 1)) << 1, n = 0;
        Node<K,V> first = (Node<K,V>)t[b];
        for (Node<K,V> e = first; e != null; e = e.next)
            ++n;
        t[b] = new Node<>(h, key, value, first);
        return n;
    }

    /* ---------------- Bins -------------- */

    /** Makes bucket b of a large table a bin. */
    final void setBin(int b, Node<K,V> first) {
        set(meta, cells, b, mask(meta), first, null);
    }

    /** Turns the chain of bucket b of a large table into a list of nodes, followed by extra if not null. */
    private void binForChain(int b, Node<K,V> extra) {
        int[] mt = meta;
        Object[] t = cells;
        Node<K,V> hd = null, tl = null;
        for (int c = b; c >= 0; ) {
            int next = nextCell(mt, c);
            Node<K,V> e = new Node<>(hashAt(mt, c, b), (K)t[c << 1], (V)t[(c << 1) + 1], null);
            if (tl == null)
                hd = e;
            else {
                tl.next = e;
                release(mt, t, c);
            }
            tl = e;
            c = next;
        }
        tl.next = extra;
        setBin(b, hd);
    }

    private V putInBin(int h, K key, V value, boolean onlyIfAbsent) {
        noteKey(key);
        Object[] t = cells;
        int b = h & (buckets(t) - 1);
        Node<K,V> p = (Node<K,V>)t[b << 1], e = null;
        Object k;
        if (p == null)
            t[b << 1] = new Node<>(h, key, value, null);
        else if (p.hash == h && ((k = p.key) == key || (key != null && key.equals(k))))
            e = p;
        else if (p instanceof TreeNode)
            e = ((TreeNode<K,V>)p).putTreeVal(t, h, key, value);
        else {
            for (int binCount = 0; ; ++binCount) {
                if ((e = p.next) == null) {
                    p.next = new Node<>(h, key, value, null);
                    if (binCount >= TREEIFY_THRESHOLD - 1)
                        treeifyBin(h);
                    break;
                }
                if (e.hash == h && ((k = e.key) == key || (key != null && key.equals(k))))
                    break;
                p = e;
            }
        }
        if (e != null) {
            V old = e.value;
            if (!onlyIfAbsent || old == null)
                e.value = value;
            return old;
        }
        ++modCount;
        if (++size > threshold)
            resize();
        return null;
    }

    /** Turns the bucket of h (a chain or a list) into a tree, or doubles the table if it is small. */
    private void treeifyBin(int h) {
        if (capacity() < MIN_TREEIFY_CAPACITY) {
            resize();
            return;
        }
        int b = h & mask(meta);
        if (firstCell(meta, b) >= 0)
            binForChain(b, null);
        Object[] t = cells;
        TreeNode<K,V> hd = null, tl = null;
        for (Node<K,V> e = (Node<K,V>)t[b << 1]; e != null; e = e.next) {
            TreeNode<K,V> p = new TreeNode<>(e.hash, e.key, e.value, null);
            if (tl == null)
                hd = p;
            else {
                p.prev = tl;
                tl.next = p;
            }
            tl = p;
        }
        t[b << 1] = hd;
        hd.treeify(t);
    }

    /* ---------------- Resizing -------------- */

    /** Allocates the table, or doubles the capacity. Capacities and thresholds follow java.util.HashMap.resize. */
    final void resize() {
        int oldCap = (meta == null) ? 0 : capacity(), oldThr = threshold;
        int newCap, newThr = 0;
        if (oldCap > 0) {
            if (oldCap >= MAX_CELLS) {
                threshold = Integer.MAX_VALUE;
                return;
            }
            newCap = oldCap << 1;
            if (oldCap >= DEFAULT_INITIAL_CAPACITY)
                newThr = oldThr << 1;
        }
        else if (oldThr > 0)
            newCap = Math.min(oldThr, MAX_CELLS);
        else {
            newCap = DEFAULT_INITIAL_CAPACITY;
            newThr = (int)(DEFAULT_LOAD_FACTOR * DEFAULT_INITIAL_CAPACITY);
        }
        if (newThr == 0)
            newThr = thresholdFor(newCap);
        threshold = newThr;
        if (oldCap == 0)
            allocate(newCap);
        else
            rehash(oldCap, newCap);
    }

    /** Sets up an empty table for this capacity and the current threshold. */
    private void allocate(int cap) {
        int[] mt;
        if (cap == DEFAULT_INITIAL_CAPACITY && threshold < SMALL_CELLS) { // the usual case, with constant sizes for the compiler
            cells = new Object[8];
            mt = new int[SMALL_HEAD + 4];
        }
        else if (cap < DEFAULT_INITIAL_CAPACITY) {
            if (threshold < SMALL_CELLS) {
                int n = cap <= 2 ? 2 : 4;
                cells = new Object[(n << 1) + Integer.numberOfTrailingZeros(16 / cap)];
                mt = new int[SMALL_HEAD + n];
            }
            else {
                cells = new Object[cap << 1];
                mt = new int[LISTS];
            }
        }
        else {
            int c = cap + overflowCells(cap);
            cells = new Object[c << 1]; // before meta, and lookups read meta first: see "Races" in docs/design/03-overflow-cells.md
            mt = new int[c + 2];
            mt[c] = cap;
        }
        meta = mt;
    }

    /** Moves everything to a table with a larger capacity, keeping the order within every bucket. */
    private void rehash(int oldCap, int cap) {
        int[] om = meta;
        Object[] ot = cells;
        allocate(cap);
        if (om.length <= SMALL) {
            rehashSmall(om, ot, oldCap);
            return;
        }
        int oldMask = oldCap - 1, mask = cap - 1;
        for (int g = 0; g < oldCap; g += 64) {
            int[] mt = meta; // here, because add may have replaced them by longer ones
            Object[] t = cells;
            long more = oldCap < BLOCKS ? moveHomes(om, ot, mt, t, g, oldCap) : copyHomes(om, ot, mt, t, g, oldCap);
            for (; more != 0; more &= more - 1) {
                int b = g + Long.numberOfTrailingZeros(more), link = om[b] & oldMask;
                if (link == oldMask) {
                    Node<K,V> e = (Node<K,V>)ot[b << 1];
                    int c = ((om[b] & ~oldMask) | b) & mask; // undo what copyHomes did: a bin is no mapping
                    cells[c << 1] = null;
                    meta[c] = 0;
                    if (e instanceof TreeNode) {
                        if (e.next == null) // java.util.HashMap moves a lone node as it is, so this stays a tree
                            setBin(e.hash & mask, e);
                        else
                            ((TreeNode<K,V>)e).split(this, b, oldCap);
                    }
                    else
                        addAll(e);
                }
                else
                    do {
                        int c = oldMask + link - 1, m = om[c];
                        add((m & ~oldMask) | b, (K)ot[c << 1], (V)ot[(c << 1) + 1]);
                        link = m & oldMask;
                    } while (link != 1);
            }
        }
    }

    /*
     * The first mapping of old bucket b is also the first of its new bucket, b or b + oldCap, and all other mappings of that come from the same old bucket.
     * Whether a cell is occupied, where its mapping goes and whether its chain continues are coin tosses for the branch predictor. So both of the following
     * methods avoid branches on that. They move the first mappings of up to 64 buckets from g on, and return a bit mask of the buckets that have more.
     */

    /** Collects the occupied cells in a bit mask, and then loops over the bits. */
    private static long moveHomes(int[] om, Object[] ot, int[] mt, Object[] t, int g, int oldCap) {
        int oldMask = oldCap - 1, mask = oldMask + oldCap;
        long first = 0, more = 0;
        for (int b = Math.min(g + 64, oldCap); --b >= g; ) {
            int link = om[b] & oldMask;
            first = (first << 1) | (-link >>> 31);
            more = (more << 1) | ((1 - link) >>> 31);
        }
        for (; first != 0; first &= first - 1) {
            int b = g + Long.numberOfTrailingZeros(first), m = om[b];
            if ((m & oldMask) != oldMask) {
                int h = (m & ~oldMask) | b, c = h & mask;
                t[c << 1] = ot[b << 1];
                t[(c << 1) + 1] = ot[(b << 1) + 1];
                mt[c] = (h & ~mask) | 1;
            }
        }
        return more;
    }

    /**
     * Copies all cells to both places, and then clears the wrong ones. Faster for big tables: copying a block needs one garbage collector barrier, moving
     * single references needs one for each, and those are expensive if the array is not in the young generation. Copies bins too.
     */
    private static long copyHomes(int[] om, Object[] ot, int[] mt, Object[] t, int g, int oldCap) {
        int oldMask = oldCap - 1, mask = oldMask + oldCap;
        System.arraycopy(ot, g << 1, t, g << 1, 128);
        System.arraycopy(ot, g << 1, t, (g + oldCap) << 1, 128);
        long more = 0;
        for (int b = g + 64; --b >= g; ) {
            int m = om[b], link = m & oldMask, h = (m & ~oldMask) | b, c = h & mask, wrong = (c ^ oldCap) << 1;
            t[wrong] = null;
            t[wrong + 1] = null;
            mt[c] = ((h & ~mask) | 1) & (-link >> 31); // 0 if the cell is empty
            more = (more << 1) | ((1 - link) >>> 31);
        }
        return more;
    }

    /** Moves everything from a small table or a table of lists to the new one, which is empty. */
    private void rehashSmall(int[] om, Object[] ot, int oldCap) {
        if (om.length == LISTS) {
            for (int b = 0; b < oldCap; b++)
                addAll((Node<K,V>)ot[b << 1]);
            return;
        }
        int[] mt = meta;
        long more = 0; // buckets with more than one mapping
        if (mt.length <= SMALL)
            more = occupied(om, 0, oldCap);
        else { // see rehash
            Object[] t = cells;
            int mask = mask(mt);
            for (long first = occupied(om, 0, oldCap); first != 0; first &= first - 1) {
                int b = Long.numberOfTrailingZeros(first), c = smallHead(om, b), h = om[SMALL_HEAD + c], d = h & mask;
                t[d << 1] = ot[c << 1];
                t[(d << 1) + 1] = ot[(c << 1) + 1];
                mt[d] = (h & ~mask) | 1;
                more |= (long)((1 - smallLink(om, c)) >>> 31) << b;
            }
        }
        for (; more != 0; more &= more - 1) {
            int c = smallHead(om, Long.numberOfTrailingZeros(more));
            if (mt.length > SMALL)
                c = nextCell(om, c);
            for (; c >= 0; c = nextCell(om, c))
                add(om[SMALL_HEAD + c], (K)ot[c << 1], (V)ot[(c << 1) + 1]);
        }
    }

    /** Adds copies of e and all nodes after it. */
    final void addAll(Node<K,V> e) {
        for (; e != null; e = e.next)
            add(e.hash, e.key, e.value);
    }

    /* ---------------- Removal -------------- */

    public V remove(Object key) {
        int h = hash(key);
        if (meta == null)
            return null;
        int c = find(h, key);
        if (c >= 0) {
            V old = (V)cells[(c << 1) + 1];
            removeCell(c, h);
            return old;
        }
        Node<K,V> e;
        if (c == IN_BIN && (e = binNode(h, key)) != null) {
            removeNode(e, true);
            return e.value;
        }
        return null;
    }

    /** Removes key if present and, with matchValue, mapped to value. */
    final boolean removeKey(int h, Object key, Object value, boolean matchValue) {
        if (meta == null)
            return false;
        int c = find(h, key);
        Object v;
        if (c >= 0) {
            if (matchValue && (v = cells[(c << 1) + 1]) != value && (value == null || !value.equals(v)))
                return false;
            removeCell(c, h);
            return true;
        }
        Node<K,V> e;
        if (c == IN_BIN && (e = binNode(h, key)) != null) {
            if (matchValue && (v = e.value) != value && (value == null || !value.equals(v)))
                return false;
            removeNode(e, true);
            return true;
        }
        return false;
    }

    /**
     * Empties cell c, whose mapping has hash h. If it is a home cell whose chain continues, the next mapping moves to c.
     * @return the cell which that mapping came from, or ABSENT
     */
    final int removeCell(int c, int h) {
        ++modCount;
        --size;
        int[] mt = meta;
        Object[] t = cells;
        if (mt.length > SMALL)
            return removeLarge(mt, t, c, h);
        int b = smallHead(mt, h), link = smallLink(mt, c);
        if (b == c)
            changeHead(mt, t, h, (c + 1) ^ (link - 1));
        else
            setSmallLink(mt, previousCell(mt, b, c), link);
        setSmallLink(mt, c, 0);
        t[c << 1] = null;
        t[(c << 1) + 1] = null;
        return ABSENT;
    }

    private static int removeLarge(int[] mt, Object[] t, int c, int h) {
        int mask = mask(mt), b = h & mask, link = mt[c] & mask;
        if (b != c) {
            int p = previousCell(mt, b, c);
            mt[p] = (mt[p] & ~mask) | link;
            release(mt, t, c);
        }
        else if (link > 1) {
            int n = mask + link - 1;
            set(mt, t, c, mt[n], t[n << 1], t[(n << 1) + 1]);
            release(mt, t, n);
            return n;
        }
        else
            set(mt, t, c, 0, null, null);
        return ABSENT;
    }

    /** The cell before c in the chain that starts at b. */
    private static int previousCell(int[] mt, int b, int c) {
        for (int n; (n = nextCell(mt, b)) != c; )
            b = n;
        return b;
    }

    /** Removes a node of a bin. */
    final void removeNode(Node<K,V> node, boolean movable) {
        Object[] t = cells;
        int b = node.hash & (buckets(t) - 1);
        Node<K,V> p = (Node<K,V>)t[b << 1];
        if (node instanceof TreeNode)
            ((TreeNode<K,V>)node).removeTreeNode(t, movable);
        else if (p == node)
            t[b << 1] = node.next;
        else {
            while (p.next != node)
                p = p.next;
            p.next = node.next;
        }
        if (t[b << 1] == null && meta.length != LISTS)
            meta[b] = 0;
        ++modCount;
        --size;
    }

    public void clear() {
        modCount++;
        if (meta != null && size > 0) {
            int[] mt = meta;
            int n = mt.length, used = n > SMALL ? mt[n - 2] : n;
            size = 0;
            loadFactor = loadFactor();
            Arrays.fill(mt, 0, used, 0);
            Arrays.fill(cells, 0, n > SMALL ? used << 1 : cells.length, null);
            if (n > SMALL) {
                mt[n - 2] = mask(mt) + 1;
                mt[n - 1] = 0;
            }
        }
    }

    public void putAll(Map<? extends K, ? extends V> m) {
        putMapEntries(m, false);
    }

    /* ---------------- Traversal -------------- */

    /** First cell of bucket b, or ABSENT if it is empty, or IN_BIN if it is a bin; that may be null in a table of lists. */
    static int firstCell(int[] mt, int b) {
        int n = mt.length;
        if (n > SMALL) {
            int mask = mask(mt), link = mt[b] & mask;
            return link == 0 ? ABSENT : link == mask ? IN_BIN : b;
        }
        return n == LISTS ? IN_BIN : smallHead(mt, b);
    }

    /** The cell after c in its chain, or ABSENT. */
    static int nextCell(int[] mt, int c) {
        int mask, link;
        if (mt.length > SMALL)
            return (link = mt[c] & (mask = mask(mt))) == 1 ? ABSENT : mask + link - 1;
        return Math.max(smallLink(mt, c) - 2, ABSENT);
    }

    /** Hash of cell c, which is in the chain of bucket b. */
    static int hashAt(int[] mt, int c, int b) {
        return mt.length > SMALL ? (mt[c] & ~mask(mt)) | b : mt[SMALL_HEAD + c];
    }

    /**
     * A bit mask of the buckets that are not empty, among from (a multiple of 64) to from + 63, for a table with this capacity.
     * Whether a bucket is empty is a coin toss for the branch predictor, so there are no branches on it. In a table of lists, all bits are set.
     */
    static long occupied(int[] mt, int from, int cap) {
        int n = mt.length;
        if (n > SMALL)
            return occupiedHomes(mt, from, cap);
        long x = n == LISTS ? -1L : (mt[0] & 0xFFFFFFFFL) | ((long)mt[1] << 32);
        x |= x >>> 1;
        x = (x | x >>> 2) & 0x1111111111111111L;
        x = (x | x >>> 3) & 0x0303030303030303L;
        x = (x | x >>> 6) & 0x000F000F000F000FL;
        x = (x | x >>> 12) & 0x000000FF000000FFL;
        return (x | x >>> 24) & ((1L << cap) - 1);
    }

    /** Whether this is a small table with cells, not a table of lists. */
    static boolean isPacked(int[] mt) {
        return mt.length <= SMALL && mt.length != LISTS;
    }

    /** The index of a small table with this capacity: for each bucket 4 bits, 0 or 1 + its first cell. */
    static long heads(int[] mt, int cap) {
        return ((mt[0] & 0xFFFFFFFFL) | ((long)mt[1] << 32)) & (-1L >>> (64 - (cap << 2)));
    }

    /** All cells of a small table with this capacity in the order of iteration, 4 bits for each: 1 + the cell, the first one in the lowest bits. */
    static long order(int[] mt, int cap) {
        long heads = heads(mt, cap);
        long links = (mt[2] & 0xFFFFFFFFL) | ((long)mt[3] << 32), order = 0;
        for (int shift = 0; heads != 0; ) {
            heads >>>= Long.numberOfTrailingZeros(heads) & ~3;
            long c = heads & 15;
            heads ^= c;
            do {
                order |= c << shift;
                shift += 4;
                c = ((links >>> ((c - 1) << 2)) & 15) - 1; // links are 1 or 2 + the next cell
            } while (c != 0);
        }
        return order;
    }

    private static long occupiedHomes(int[] mt, int from, int cap) {
        long w = 0;
        int mask = cap - 1;
        for (int b = Math.min(from + 64, cap); --b >= from; )
            w = (w << 1) | (-(mt[b] & mask) >>> 31);
        return w;
    }

    static <K,V> Node<K,V> firstNode(Object[] t, int b) {
        return (Node<K,V>)t[b << 1];
    }

    /** Finds the mapping whose key is the given object, without calling equals. Used to follow mappings that were moved. */
    final int findSame(int h, Object key) {
        int[] mt = meta;
        if (mt == null)
            return ABSENT;
        Object[] t = cells;
        int b = mt.length > SMALL ? h & mask(mt) : h & 15, c = firstCell(mt, b);
        while (c >= 0 && (hashAt(mt, c, b) != h || t[c << 1] != key))
            c = nextCell(mt, c);
        return c;
    }

    final Node<K,V> findSameNode(int h, Object key) {
        Node<K,V> e = firstNode(cells, h & (buckets(cells) - 1));
        while (e != null && (e.hash != h || e.key != key))
            e = e.next;
        return e;
    }

    /** Sets the value of the mapping whose key is this object, if there still is one. */
    final boolean setSame(int h, Object key, V value) {
        int c = findSame(h, key);
        if (c >= 0) {
            cells[(c << 1) + 1] = value;
            return true;
        }
        Node<K,V> e;
        if (c == IN_BIN && (e = findSameNode(h, key)) != null) {
            e.value = value;
            return true;
        }
        return false;
    }

    /** Value of the mapping whose key is this object, or absent if there is none. */
    final V getSame(int h, Object key, V absent) {
        int c = findSame(h, key);
        if (c >= 0)
            return (V)cells[(c << 1) + 1];
        Node<K,V> e;
        return (c == IN_BIN && (e = findSameNode(h, key)) != null) ? e.value : absent;
    }

    /** What a traversal passes to the function: see {@link #visit}. */
    static final int KEYS = 0, VALUES = 1, ENTRIES = 2, PAIRS = 3, REPLACE = 4;

    /** Applies f to one mapping, which is in the given cell, or in node e if that is not null. */
    final void visit(int what, Object f, int h, K key, V value, int cell, Node<K,V> e) {
        switch (what) {
            case KEYS -> ((Consumer<? super K>)f).accept(key);
            case VALUES -> ((Consumer<? super V>)f).accept(value);
            case ENTRIES -> ((Consumer<? super Map.Entry<K,V>>)f).accept(entry(h, key, value, cell, e));
            case PAIRS -> ((BiConsumer<? super K, ? super V>)f).accept(key, value);
            default -> {
                int[] mt = meta;
                int mc = modCount;
                V v = ((BiFunction<? super K, ? super V, ? extends V>)f).apply(key, value);
                if (meta != mt || modCount != mc)
                    setSame(h, key, v);
                else if (e != null)
                    e.value = v;
                else
                    cells[(cell << 1) + 1] = v;
            }
        }
    }

    /**
     * Visits the mapping in cell c or node e (unless c is ABSENT), which belongs to bucket b, the rest of its bucket, and then the buckets
     * next to hi - 1. The callers check for concurrent modification afterwards, as java.util.HashMap does. If the function makes the
     * table grow, the traversal ends with the current bucket: java.util.HashMap empties the old table, which it is traversing.
     */
    final void traverse(int what, Object f, int next, int hi, int b, int c, Node<K,V> e) {
        int[] mt = meta;
        Object[] t = cells;
        int mc = modCount, cap = capacity(), base = next & ~63;
        long bits = next < hi ? occupied(mt, base, cap) & (-1L << next) : 0; // buckets still to visit, of the 64 from base on
        for (;;) {
            while (c != ABSENT) {
                Position<K,V> p;
                if (c >= 0) {
                    int h = hashAt(mt, c, b), n = nextCell(mt, c), nh = 0;
                    K k = (K)t[c << 1];
                    Object nk = null;
                    if (n >= 0) {
                        nh = hashAt(mt, n, b);
                        nk = t[n << 1];
                    }
                    visit(what, f, h, k, (V)t[(c << 1) + 1], c, null);
                    if (meta == mt && modCount == mc) {
                        c = n;
                        continue;
                    }
                    p = after(h, k, n >= 0, nh, nk);
                }
                else {
                    int h = e.hash;
                    visit(what, f, h, e.key, e.value, c, e);
                    if (meta == mt && modCount == mc) {
                        if ((e = e.next) == null)
                            c = ABSENT;
                        continue;
                    }
                    p = meta == mt ? new Position<>(e.next == null ? ABSENT : IN_BIN, e.next, b) : after(h, e.key, false, 0, null);
                }
                mt = meta;
                t = cells;
                mc = modCount;
                c = p.cell;
                e = p.node;
                b = p.bucket;
                if (capacity() != cap)
                    hi = 0;
                else if (next < hi)
                    bits = occupied(mt, base, cap) & (-1L << next);
            }
            if (next >= hi)
                break;
            while (bits == 0 && (base += 64) < hi)
                bits = occupied(mt, base, cap);
            if (bits == 0 || (b = base + Long.numberOfTrailingZeros(bits)) >= hi)
                break;
            bits &= bits - 1;
            if (((next = b + 1) & 63) == 0) { // keep next in the group of base
                base = next;
                bits = next < hi ? occupied(mt, base, cap) : 0;
            }
            if ((c = firstCell(mt, b)) == IN_BIN && (e = firstNode(t, b)) == null)
                c = ABSENT;
        }
    }

    /** traverse for a whole small table; short, so that the JIT compiler can inline it. If a function changes the map, traverse does the rest. */
    final void traversePacked(int what, Object f) {
        int[] mt = meta;
        Object[] t = cells;
        long order = order(mt, capacity());
        if (order == 0)
            return;
        int mc = modCount, n = ((int)order & 15) - 1, h, nh = mt[SMALL_HEAD + n];
        Object k, nk = t[n << 1];
        do {
            int c = n;
            h = nh;
            k = nk;
            order >>>= 4;
            if ((n = ((int)order & 15) - 1) >= 0) {
                nh = mt[SMALL_HEAD + n];
                nk = t[n << 1];
            }
            visit(what, f, h, (K)k, (V)t[(c << 1) + 1], c, null);
            if (meta != mt || modCount != mc) {
                int cap = 16 >> (t.length - ((mt.length - SMALL_HEAD) << 1)), b = h & (cap - 1);
                Position<K,V> p = after(h, k, n >= 0 && (nh & (cap - 1)) == b, nh, nk);
                traverse(what, f, b + 1, capacity() == cap ? cap : 0, p.bucket, p.cell, p.node);
                return;
            }
        } while (n >= 0);
    }

    /** A place in the table: a cell, or IN_BIN and a node, or ABSENT. */
    record Position<K,V>(int cell, Node<K,V> node, int bucket) {}

    final Position<K,V> positionOf(int h, Object key) {
        int c = findSame(h, key);
        Node<K,V> e = (c == IN_BIN) ? findSameNode(h, key) : null;
        return new Position<>((c == IN_BIN && e == null) ? ABSENT : c, e, h & (capacity() - 1));
    }

    /** The map was changed. Finds the mapping that now follows k in its bucket, or if k is gone, the one that followed it before (nk, if more). */
    private Position<K,V> after(int h, Object k, boolean more, int nh, Object nk) {
        Position<K,V> p = positionOf(h, k);
        if (p.cell >= 0)
            return new Position<>(nextCell(meta, p.cell), null, p.bucket);
        if (p.cell == IN_BIN)
            return new Position<>(p.node.next == null ? ABSENT : IN_BIN, p.node.next, p.bucket);
        return more ? positionOf(nh, nk) : p;
    }

    /** Visits everything, then reports a concurrent modification if there was one. */
    private void traverseAll(int what, Object f) {
        if (f == null)
            throw new NullPointerException();
        if (size > 0 && meta != null) {
            int mc = modCount;
            if (isPacked(meta))
                traversePacked(what, f);
            else
                traverse(what, f, 0, capacity(), 0, ABSENT, null);
            if (modCount != mc)
                throw new ConcurrentModificationException();
        }
    }

    public boolean containsValue(Object value) {
        int[] mt = meta;
        if (mt != null && size > 0) {
            Object[] t = cells;
            Object v;
            int cap = capacity();
            for (int base = 0; base < cap; base += 64)
            for (long bits = occupied(mt, base, cap); bits != 0; bits &= bits - 1) {
                int b = base + Long.numberOfTrailingZeros(bits), c = firstCell(mt, b);
                if (c == IN_BIN) {
                    for (Node<K,V> e = firstNode(t, b); e != null; e = e.next)
                        if ((v = e.value) == value || (value != null && value.equals(v)))
                            return true;
                }
                else
                    for (; c >= 0; c = nextCell(mt, c))
                        if ((v = t[(c << 1) + 1]) == value || (value != null && value.equals(v)))
                            return true;
            }
        }
        return false;
    }

    final <T> T[] prepareArray(T[] a) {
        int size = this.size;
        if (a.length < size)
            return (T[])java.lang.reflect.Array.newInstance(a.getClass().getComponentType(), size);
        if (a.length > size)
            a[size] = null;
        return a;
    }

    /** Copies keys (which = 0) or values (which = 1) into a. */
    final <T> T[] toArray(T[] a, int which) {
        Object[] r = a;
        int[] mt = meta;
        if (size > 0 && mt != null) {
            Object[] t = cells;
            int cap = capacity(), i = 0;
            if (isPacked(mt)) {
                for (long o = order(mt, cap); o != 0; o >>>= 4)
                    r[i++] = t[((((int)o & 15) - 1) << 1) + which];
                return a;
            }
            for (int base = 0; base < cap; base += 64)
            for (long bits = occupied(mt, base, cap); bits != 0; bits &= bits - 1) {
                int b = base + Long.numberOfTrailingZeros(bits), c = firstCell(mt, b);
                if (c == IN_BIN) {
                    for (Node<K,V> e = firstNode(t, b); e != null; e = e.next)
                        r[i++] = which == 0 ? e.key : e.value;
                }
                else
                    for (; c >= 0; c = nextCell(mt, c))
                        r[i++] = t[(c << 1) + which];
            }
        }
        return a;
    }

    /* ---------------- Views -------------- */

    public Set<K> keySet() {
        Set<K> ks = keySetView;
        if (ks == null) {
            ks = new KeySet();
            keySetView = ks;
        }
        return ks;
    }

    final class KeySet extends AbstractSet<K> {
        public final int size()                 { return size; }
        public final void clear()               { HashMap.this.clear(); }
        public final Iterator<K> iterator()     { return new KeyIterator(); }
        public final boolean contains(Object o) { return containsKey(o); }
        public final boolean remove(Object key) { return removeKey(hash(key), key, null, false); }
        public final Spliterator<K> spliterator() { return new KeySpliterator<>(HashMap.this, 0, -1, 0, 0); }
        public Object[] toArray()               { return HashMap.this.toArray(new Object[size], 0); }
        public <T> T[] toArray(T[] a)           { return HashMap.this.toArray(prepareArray(a), 0); }
        public final void forEach(Consumer<? super K> action) { traverseAll(KEYS, action); }
    }

    public Collection<V> values() {
        Collection<V> vs = valuesView;
        if (vs == null) {
            vs = new Values();
            valuesView = vs;
        }
        return vs;
    }

    final class Values extends AbstractCollection<V> {
        public final int size()                 { return size; }
        public final void clear()               { HashMap.this.clear(); }
        public final Iterator<V> iterator()     { return new ValueIterator(); }
        public final boolean contains(Object o) { return containsValue(o); }
        public final Spliterator<V> spliterator() { return new ValueSpliterator<>(HashMap.this, 0, -1, 0, 0); }
        public Object[] toArray()               { return HashMap.this.toArray(new Object[size], 1); }
        public <T> T[] toArray(T[] a)           { return HashMap.this.toArray(prepareArray(a), 1); }
        public final void forEach(Consumer<? super V> action) { traverseAll(VALUES, action); }
    }

    public Set<Map.Entry<K,V>> entrySet() {
        Set<Map.Entry<K,V>> es;
        return (es = entrySet) == null ? (entrySet = new EntrySet()) : es;
    }

    final class EntrySet extends AbstractSet<Map.Entry<K,V>> {
        public final int size()                 { return size; }
        public final void clear()               { HashMap.this.clear(); }
        public final Iterator<Map.Entry<K,V>> iterator() { return new EntryIterator(); }
        public final boolean contains(Object o) {
            if (!(o instanceof Map.Entry<?, ?> e))
                return false;
            Object key = e.getKey();
            if (meta == null)
                return false;
            int h = hash(key), c = find(h, key);
            Node<K,V> n;
            if (c >= 0)
                return Objects.equals(cells[c << 1], e.getKey()) && Objects.equals(cells[(c << 1) + 1], e.getValue());
            return c == IN_BIN && (n = binNode(h, key)) != null && n.equals(e);
        }
        public final boolean remove(Object o) {
            if (o instanceof Map.Entry<?, ?> e) {
                Object key = e.getKey();
                Object value = e.getValue();
                return removeKey(hash(key), key, value, true);
            }
            return false;
        }
        public final Spliterator<Map.Entry<K,V>> spliterator() { return new EntrySpliterator<>(HashMap.this, 0, -1, 0, 0); }
        public final void forEach(Consumer<? super Map.Entry<K,V>> action) { traverseAll(ENTRIES, action); }
    }

    /**
     * An entry handed out by the entry set. java.util.HashMap hands out its nodes, so an entry must show later changes of the value
     * and write through. If the mapping has moved, it is found again by key identity. If it is gone, the entry lives on with the
     * value it last saw. One class for cells and nodes, so that the compiler sees one allocation, which it can usually remove.
     */
    static final class CellEntry<K,V> implements Map.Entry<K,V> {
        final HashMap<K,V> map;
        final Object key;   // the node, if the mapping was in a bin
        Object value;       // last value seen; for a node, the metadata array at the time: the node is good until the table is replaced
        final int hash;
        final int slot;     // index of the key in map.cells, or negative if the mapping was in a bin

        CellEntry(HashMap<K,V> map, int hash, Object key, Object value, int slot) {
            this.map = map;
            this.hash = hash;
            this.key = key;
            this.value = value;
            this.slot = slot;
        }

        public K getKey() { return slot >= 0 ? (K)key : ((Node<K,V>)key).key; }

        /** Whether the mapping is still in its cell. */
        private boolean inPlace(Object[] t) {
            int s = slot;
            Object k = key;
            return k != null && t != null && s < t.length - 1 && t[s] == k;
        }

        public V getValue() {
            if (slot < 0)
                return nodeValue();
            Object[] t = map.cells;
            Object v = inPlace(t) ? t[slot + 1] : map.getSame(hash, key, (V)value);
            value = v;
            return (V)v;
        }

        private V nodeValue() {
            Node<K,V> e = (Node<K,V>)key;
            if (map.meta != value) // else e is still the map's node
                e.value = map.getSame(hash, e.key, e.value);
            return e.value;
        }

        public V setValue(V newValue) {
            V old = getValue();
            Object[] t = map.cells;
            if (slot >= 0) {
                if (inPlace(t))
                    t[slot + 1] = newValue;
                else
                    map.setSame(hash, key, newValue);
                value = newValue;
            }
            else {
                Node<K,V> e = (Node<K,V>)key;
                if (map.meta != value)
                    map.setSame(hash, e.key, newValue);
                e.value = newValue;
            }
            return old;
        }

        public String toString() { return getKey() + "=" + getValue(); }
        public int hashCode()    { return Objects.hashCode(getKey()) ^ Objects.hashCode(getValue()); }
        public boolean equals(Object o) {
            return o == this || (o instanceof Map.Entry<?, ?> e
                && Objects.equals(getKey(), e.getKey()) && Objects.equals(getValue(), e.getValue()));
        }
    }

    /** The entry for a mapping, which is in the given cell, or in node e if that is not null. */
    final Map.Entry<K,V> entry(int h, K key, V value, int cell, Node<K,V> e) {
        return new CellEntry<>(this, h, e == null ? key : e, e == null ? value : meta, cell << 1);
    }

    /* ---------------- Map's default methods -------------- */

    @Override
    public V putIfAbsent(K key, V value) {
        return putVal(hash(key), key, value, true);
    }

    @Override
    public boolean remove(Object key, Object value) {
        return removeKey(hash(key), key, value, true);
    }

    @Override
    public boolean replace(K key, V oldValue, V newValue) {
        if (meta == null)
            return false;
        int h = hash(key), c = find(h, key);
        Object v;
        if (c >= 0) {
            int s = (c << 1) + 1;
            if ((v = cells[s]) == oldValue || (v != null && v.equals(oldValue))) {
                cells[s] = newValue;
                return true;
            }
            return false;
        }
        Node<K,V> e;
        if (c == IN_BIN && (e = binNode(h, key)) != null && ((v = e.value) == oldValue || (v != null && v.equals(oldValue)))) {
            e.value = newValue;
            return true;
        }
        return false;
    }

    @Override
    public V replace(K key, V value) {
        if (meta == null)
            return null;
        int h = hash(key), c = find(h, key);
        if (c >= 0) {
            int s = (c << 1) + 1;
            V old = (V)cells[s];
            cells[s] = value;
            return old;
        }
        Node<K,V> e;
        if (c == IN_BIN && (e = binNode(h, key)) != null) {
            V old = e.value;
            e.value = value;
            return old;
        }
        return null;
    }

    /**
     * Sets the value of a mapping after a function was called. mt, t: the table before that; the mapping was in cell c, or in node e if c is negative.
     * The function may have made the table grow, which is possible without a modCount change.
     */
    private void setComputed(int[] mt, Object[] t, int c, Node<K,V> e, int h, V v) {
        if (meta != mt)
            setSame(h, c >= 0 ? t[c << 1] : e.key, v);
        else if (c >= 0)
            t[(c << 1) + 1] = v;
        else
            e.value = v;
    }

    /** Inserts a mapping that compute, computeIfAbsent or merge found to be absent. The table grows on the next such call, not now. */
    private void insertComputed(int h, K key, V value) {
        noteKey(key);
        int[] mt = meta;
        Object[] t = cells;
        int b;
        if (mt.length > SMALL && firstCell(mt, b = h & mask(mt)) == IN_BIN && t[b << 1] instanceof TreeNode<?,?> r)
            ((TreeNode<K,V>)r).putTreeVal(t, h, key, value);
        else
            addFirst(h, key, value);
        ++modCount;
        ++size;
    }

    @Override
    public V computeIfAbsent(K key, Function<? super K, ? extends V> mappingFunction) {
        if (mappingFunction == null)
            throw new NullPointerException();
        int h = hash(key);
        if (size > threshold || meta == null)
            resize();
        int c = find(h, key);
        Node<K,V> e = null;
        if (c >= 0) {
            Object v = cells[(c << 1) + 1];
            if (v != null)
                return (V)v;
        }
        else if (c == IN_BIN && (e = binNodeForCompute(h, key)) != null && e.value != null)
            return e.value;
        int mc = modCount;
        int[] mt = meta;
        Object[] t = cells;
        V v = mappingFunction.apply(key);
        if (mc != modCount)
            throw new ConcurrentModificationException();
        if (v == null)
            return null;
        if (c >= 0 || e != null)
            setComputed(mt, t, c, e, h, v);
        else
            insertComputed(h, key, v);
        return v;
    }

    @Override
    public V computeIfPresent(K key, BiFunction<? super K, ? super V, ? extends V> remappingFunction) {
        if (remappingFunction == null)
            throw new NullPointerException();
        if (meta == null)
            return null;
        int h = hash(key), c = find(h, key);
        Node<K,V> e = null;
        V old;
        if (c >= 0)
            old = (V)cells[(c << 1) + 1];
        else if (c == IN_BIN && (e = binNode(h, key)) != null)
            old = e.value;
        else
            return null;
        if (old == null)
            return null;
        int mc = modCount;
        int[] mt = meta;
        Object[] t = cells;
        V v = remappingFunction.apply(key, old);
        if (mc != modCount)
            throw new ConcurrentModificationException();
        if (v == null)
            removeKey(hash(key), key, null, false);
        else if (c >= 0 && meta == mt) // the usual case of setComputed, here because the JIT compiler does not always inline that
            t[(c << 1) + 1] = v;
        else
            setComputed(mt, t, c, e, h, v);
        return v;
    }

    @Override
    public V compute(K key, BiFunction<? super K, ? super V, ? extends V> remappingFunction) {
        if (remappingFunction == null)
            throw new NullPointerException();
        int h = hash(key);
        if (size > threshold || meta == null)
            resize();
        int c = find(h, key);
        Node<K,V> e = (c == IN_BIN) ? binNodeForCompute(h, key) : null;
        V old = (c >= 0) ? (V)cells[(c << 1) + 1] : (e != null) ? e.value : null;
        int mc = modCount;
        int[] mt = meta;
        Object[] t = cells;
        V v = remappingFunction.apply(key, old);
        if (mc != modCount)
            throw new ConcurrentModificationException();
        if (c >= 0 || e != null) {
            if (v == null)
                removeKey(h, key, null, false);
            else if (c >= 0 && meta == mt) // the usual case of setComputed, here because the JIT compiler does not always inline that
                t[(c << 1) + 1] = v;
            else
                setComputed(mt, t, c, e, h, v);
        }
        else if (v != null)
            insertComputed(h, key, v);
        return v;
    }

    @Override
    public V merge(K key, V value, BiFunction<? super V, ? super V, ? extends V> remappingFunction) {
        if (value == null || remappingFunction == null)
            throw new NullPointerException();
        int h = hash(key);
        if (size > threshold || meta == null)
            resize();
        int c = find(h, key);
        Node<K,V> e = (c == IN_BIN) ? binNodeForCompute(h, key) : null;
        if (c < 0 && e == null) {
            insertComputed(h, key, value);
            return value;
        }
        int[] mt = meta;
        Object[] t = cells;
        V old = (c >= 0) ? (V)t[(c << 1) + 1] : e.value, v = value;
        if (old != null) {
            int mc = modCount;
            v = remappingFunction.apply(old, value);
            if (mc != modCount)
                throw new ConcurrentModificationException();
        }
        if (v == null)
            removeKey(h, key, null, false);
        else if (c >= 0 && meta == mt) // the usual case of setComputed, here because the JIT compiler does not always inline that
            t[(c << 1) + 1] = v;
        else
            setComputed(mt, t, c, e, h, v);
        return v;
    }

    @Override
    public void forEach(BiConsumer<? super K, ? super V> action) {
        traverseAll(PAIRS, action);
    }

    @Override
    public void replaceAll(BiFunction<? super K, ? super V, ? extends V> function) {
        traverseAll(REPLACE, function);
    }

    /* ---------------- Cloning and serialization -------------- */

    @Override
    public Object clone() {
        HashMap<K,V> result;
        try {
            result = (HashMap<K,V>)super.clone();
        } catch (CloneNotSupportedException e) {
            throw new InternalError(e);
        }
        result.reinitialize();
        result.loadFactor = loadFactor();
        result.putMapEntries(this, true);
        return result;
    }

    final float loadFactor() { return Math.abs(loadFactor); }

    void reinitialize() {
        meta = null;
        cells = null;
        entrySet = null;
        keySetView = null;
        valuesView = null;
        modCount = 0;
        threshold = 0;
        size = 0;
    }

    @java.io.Serial
    private void writeObject(ObjectOutputStream s) throws IOException {
        int buckets = capacity();
        ObjectOutputStream.PutField fields = s.putFields(); // the same stream as defaultWriteObject, but with the real load factor
        fields.put("threshold", threshold);
        fields.put("loadFactor", loadFactor());
        s.writeFields();
        s.writeInt(buckets);
        s.writeInt(size);
        int[] mt = meta;
        if (size > 0 && mt != null) {
            Object[] t = cells;
            for (int base = 0; base < buckets; base += 64)
                for (long bits = occupied(mt, base, buckets); bits != 0; bits &= bits - 1) {
                    int b = base + Long.numberOfTrailingZeros(bits), c = firstCell(mt, b);
                    if (c == IN_BIN) {
                        for (Node<K,V> e = firstNode(t, b); e != null; e = e.next) {
                            s.writeObject(e.key);
                            s.writeObject(e.value);
                        }
                    }
                    else
                        for (; c >= 0; c = nextCell(mt, c)) {
                            s.writeObject(t[c << 1]);
                            s.writeObject(t[(c << 1) + 1]);
                        }
                }
        }
    }

    @java.io.Serial
    private void readObject(ObjectInputStream s) throws IOException, ClassNotFoundException {
        ObjectInputStream.GetField fields = s.readFields();
        float lf = fields.get("loadFactor", 0.75f);
        if (lf <= 0 || Float.isNaN(lf))
            throw new InvalidObjectException("Illegal load factor: " + lf);
        lf = Math.clamp(lf, 0.25f, 4.0f);
        loadFactor = lf;
        reinitialize();
        s.readInt();                // Read and ignore number of buckets
        int mappings = s.readInt(); // Read number of mappings (size)
        if (mappings < 0)
            throw new InvalidObjectException("Illegal mappings count: " + mappings);
        if (mappings > 0) {
            double dc = Math.ceil(mappings / (double)lf);
            int cap = ((dc < DEFAULT_INITIAL_CAPACITY) ? DEFAULT_INITIAL_CAPACITY :
                       (dc >= MAXIMUM_CAPACITY) ? MAXIMUM_CAPACITY : tableSizeFor((int)dc));
            checkArray(s, cap);
            threshold = cap;
            resize();
            for (int i = 0; i < mappings; i++) {
                K key = (K)s.readObject();
                V value = (V)s.readObject();
                putVal(hash(key), key, value, false);
            }
        }
    }

    /** Applies the stream's filter to the arrays about to be allocated. */
    private static void checkArray(ObjectInputStream s, int cap) throws IOException {
        //@base jdk.internal.access.SharedSecrets.getJavaObjectInputStreamAccess().checkArray(s, Map.Entry[].class, cap);
    }

    public static <K, V> HashMap<K, V> newHashMap(int numMappings) {
        if (numMappings < 0)
            throw new IllegalArgumentException("Negative number of mappings: " + numMappings);
        return new HashMap<>(calculateHashMapCapacity(numMappings));
    }

    static int calculateHashMapCapacity(int numMappings) {
        return (int)Math.ceil(numMappings / (double)DEFAULT_LOAD_FACTOR);
    }

    /* ---------------- Iterators -------------- */

    abstract class HashIterator {
        int[] mt;              // the table the positions refer to
        Object[] t;
        int cap;               // its capacity
        int index;             // next bucket to look at
        int base;              // first of the 64 buckets that bits is about; or -1: the table is small, and bits are the cells after nextCell, see order
        long bits;             // non-empty buckets from index on, see occupied
        int bucket;            // the bucket of the next mapping (index and bucket are not used if base is -1)
        int nextCell;          // cell of the next mapping, ABSENT if none, IN_BIN if it is nextNode
        int current;           // cell of the mapping returned last, ABSENT if none or removed, IN_BIN if it is currentNode
        int currentHash;       // its hash, if it is in a cell
        int expectedModCount;
        Node<K,V> nextNode;
        Node<K,V> currentNode;

        HashIterator() {
            expectedModCount = modCount;
            nextCell = current = ABSENT;
            if (size > 0) {
                mt = meta;
                t = cells;
                cap = capacity();
                if (isPacked(mt)) {
                    base = -1;
                    bits = heads(mt, cap);
                }
                else
                    bits = occupied(mt, 0, cap);
                nextBucket();
            }
        }

        /**
         * Goes to the next bucket, or in a small table to the next mapping. This is one method, because the JIT compiler only inlines it if it is called
         * most of the time. If it does not, the iterator becomes a real object, which makes iterating over small maps twice as slow.
         */
        private void nextBucket() {
            long w = bits;
            int b, c;
            if (base < 0) {
                if ((c = nextCell) >= 0 && (b = smallLink(mt, c)) != 1) {
                    nextCell = b - 2;
                    return;
                }
                w >>>= Long.numberOfTrailingZeros(w) & ~3; // the next cell in the index; if w is 0, this leaves 0
                nextCell = ((int)w & 15) - 1;
                bits = w & ~15L;
                return;
            }
            do {
                while (w == 0) {
                    if ((base += 64) >= cap) {
                        nextCell = ABSENT;
                        return;
                    }
                    w = occupied(mt, base, cap);
                }
                b = base + Long.numberOfTrailingZeros(w);
                w &= w - 1;
                if ((c = firstCell(mt, b)) == IN_BIN && (nextNode = firstNode(t, b)) == null)
                    c = ABSENT;
            } while (c == ABSENT);
            bits = w;
            index = 1 + (bucket = b);
            nextCell = c;
        }

        public final boolean hasNext() {
            return nextCell != ABSENT;
        }

        /** Moves on. Returns the cell of the mapping now current, or IN_BIN if it is currentNode. */
        final int advance() {
            if (modCount != expectedModCount)
                throw new ConcurrentModificationException();
            int c = nextCell;
            if (c == ABSENT)
                throw new NoSuchElementException();
            if (meta != mt)
                c = relocate(c);
            current = c;
            if (c >= 0) {
                currentHash = hashAt(mt, c, bucket);
                if (base < 0 || (nextCell = nextCell(mt, c)) == ABSENT)
                    nextBucket();
            }
            else if ((nextNode = (currentNode = nextNode).next) == null)
                nextBucket();
            return c;
        }

        /** The table grew without a modCount change (a compute method did it). Finds the next mapping in the new one. */
        private int relocate(int c) {
            if (base < 0) {
                base = 0;
                index = 1 + (mt[SMALL_HEAD + c] & (cap - 1));
            }
            Position<K,V> p = c >= 0 ? positionOf(hashAt(mt, c, bucket), t[c << 1])
                : nextNode instanceof RemovedNode ? new Position<>(IN_BIN, nextNode, bucket) : positionOf(nextNode.hash, nextNode.key);
            mt = meta;
            t = cells;
            cap = capacity();
            bits = index < base + 64 ? occupied(mt, base, cap) & (-1L << index) : 0; // go on after the old bucket, like java.util.HashMap
            nextNode = p.node;
            bucket = p.bucket;
            return p.cell;
        }

        /**
         * The next mapping is the one that is about to be removed: this happens if the table has grown during the iteration, and its new bucket comes
         * after the old one. java.util.HashMap returns its node once more, and removing it once more does nothing.
         */
        private void visitAgain(int c, int h, Node<K,V> e) {
            nextNode = c >= 0 ? new RemovedNode<>(h, (K)t[c << 1], (V)t[(c << 1) + 1], null) : new RemovedNode<>(e.hash, e.key, e.value, e.next);
            nextCell = IN_BIN;
        }

        public final void remove() {
            int c = current, h = currentHash;
            if (c == ABSENT)
                throw new IllegalStateException();
            if (modCount != expectedModCount)
                throw new ConcurrentModificationException();
            Node<K,V> e = currentNode;
            current = ABSENT;
            if (c == nextCell && (c >= 0 || e == nextNode))
                visitAgain(c, h, e);
            if (e instanceof RemovedNode && c < 0)
                return;
            boolean same = (meta == mt);
            if (!same) { // the next mapping will be relocated by key on the next advance()
                Position<K,V> p = c >= 0 ? positionOf(h, t[c << 1]) : positionOf(e.hash, e.key);
                c = p.cell;
                e = p.node;
            }
            if (c >= 0) {
                int moved = removeCell(c, h);
                if (same && moved >= 0 && moved == nextCell)
                    nextCell = c;
            }
            else
                removeNode(e, false);
            expectedModCount = modCount;
        }
    }

    /** See {@link HashIterator#visitAgain}. */
    static final class RemovedNode<K,V> extends Node<K,V> {
        RemovedNode(int hash, K key, V value, Node<K,V> next) {
            super(hash, key, value, next);
        }
    }

    final class KeyIterator extends HashIterator implements Iterator<K> {
        public final K next() {
            int c = advance();
            return c >= 0 ? (K)t[c << 1] : currentNode.key;
        }
    }

    final class ValueIterator extends HashIterator implements Iterator<V> {
        public final V next() {
            int c = advance();
            return c >= 0 ? (V)t[(c << 1) + 1] : currentNode.value;
        }
    }

    final class EntryIterator extends HashIterator implements Iterator<Map.Entry<K,V>> {
        public final Map.Entry<K,V> next() {
            int c = advance(), h;
            Object k, v;
            if (c >= 0) {
                h = currentHash;
                k = t[c << 1];
                v = t[(c << 1) + 1];
            }
            else {
                h = currentNode.hash;
                k = currentNode;
                v = mt;
            }
            return new CellEntry<>(HashMap.this, h, k, v, c << 1);
        }
    }

    /* ---------------- Spliterators -------------- */

    abstract static class HashMapSpliterator<K,V> {
        final HashMap<K,V> map;
        int index;             // next bucket to look at
        int fence;             // one past the last bucket
        int est;               // size estimate
        int expectedModCount;  // for comodification checks
        int cell = ABSENT;     // next mapping of the bucket before index, if any; IN_BIN if it is node
        Node<K,V> node;
        int bucket;            // the bucket of cell or node
        int[] mt;              // the table that cell refers to
        int nextHash;          // hash, key and value of the mapping in cell
        Object nextKey, nextValue;

        HashMapSpliterator(HashMap<K,V> m, int origin, int fence, int est, int expectedModCount) {
            this.map = m;
            this.index = origin;
            this.fence = fence;
            this.est = est;
            this.expectedModCount = expectedModCount;
        }

        final int getFence() {
            int hi;
            if ((hi = fence) < 0) {
                HashMap<K,V> m = map;
                est = m.size;
                expectedModCount = m.modCount;
                hi = fence = (m.meta == null) ? 0 : m.capacity();
            }
            return hi;
        }

        public final long estimateSize() {
            getFence();
            return (long)est;
        }

        final boolean advance(int what, Object action) {
            if (action == null)
                throw new NullPointerException();
            HashMap<K,V> m = map;
            int hi;
            int[] mt = m.meta;
            if (mt == null || m.capacity() < (hi = getFence()))
                return false;
            Object[] t = m.cells;
            if (cell != ABSENT && !relocate(m)) {
                visitRemoved(m, what, action);
                throw new ConcurrentModificationException();
            }
            this.mt = mt;
            while (cell != ABSENT || index < hi) {
                int c = cell;
                if (c == ABSENT)
                    move(mt, t, firstCell(mt, bucket = index++));
                else {
                    if (c >= 0) {
                        int h = nextHash;
                        move(mt, t, nextCell(mt, c));
                        m.visit(what, action, h, (K)t[c << 1], (V)t[(c << 1) + 1], c, null);
                    }
                    else {
                        Node<K,V> e = node;
                        if ((node = e.next) == null)
                            cell = ABSENT;
                        m.visit(what, action, e.hash, e.key, e.value, c, e);
                    }
                    if (m.modCount != expectedModCount)
                        throw new ConcurrentModificationException();
                    return true;
                }
            }
            return false;
        }

        /** Makes c the next cell. IN_BIN: the first node of the bucket. */
        private void move(int[] mt, Object[] t, int c) {
            if (c >= 0) {
                nextKey = t[c << 1];
                nextValue = t[(c << 1) + 1];
                nextHash = hashAt(mt, c, bucket);
            }
            else if (c == IN_BIN && (node = firstNode(t, bucket)) == null)
                c = ABSENT;
            cell = c;
        }

        /** Finds the next mapping again if the map has changed since the last call. False if it was removed. */
        private boolean relocate(HashMap<K,V> m) {
            if (m.meta == mt && m.modCount == expectedModCount)
                return true;
            if (cell == IN_BIN) {
                nextHash = node.hash;
                nextKey = node.key;
                nextValue = node.value;
            }
            Position<K,V> p = m.positionOf(nextHash, nextKey);
            cell = p.cell;
            node = p.node;
            bucket = p.bucket;
            return cell != ABSENT;
        }

        /** java.util.HashMap still visits a mapping that was removed when it was next. */
        private void visitRemoved(HashMap<K,V> m, int what, Object action) {
            m.visit(what, action, nextHash, (K)nextKey, (V)nextValue, 0, null);
        }

        final void rest(int what, Object action) {
            if (action == null)
                throw new NullPointerException();
            HashMap<K,V> m = map;
            int hi, mc;
            if ((hi = fence) < 0) {
                mc = expectedModCount = m.modCount;
                hi = fence = (m.meta == null) ? 0 : m.capacity();
            }
            else
                mc = expectedModCount;
            int b = index;
            if (m.meta != null && m.capacity() >= hi && (b < (index = hi) || cell != ABSENT)) {
                if (cell != ABSENT && !relocate(m))
                    visitRemoved(m, what, action);
                int c = cell;
                Node<K,V> e = node;
                cell = ABSENT;
                node = null;
                nextKey = nextValue = null;
                if (b == 0 && c == ABSENT && isPacked(m.meta) && hi == m.capacity())
                    m.traversePacked(what, action);
                else
                    m.traverse(what, action, b, hi, bucket, c, e);
                if (m.modCount != mc)
                    throw new ConcurrentModificationException();
            }
        }
    }

    static final class KeySpliterator<K,V> extends HashMapSpliterator<K,V> implements Spliterator<K> {
        KeySpliterator(HashMap<K,V> m, int origin, int fence, int est, int expectedModCount) {
            super(m, origin, fence, est, expectedModCount);
        }
        public KeySpliterator<K,V> trySplit() {
            int hi = getFence(), lo = index, mid = (lo + hi) >>> 1;
            return (lo >= mid || cell != ABSENT) ? null : new KeySpliterator<>(map, lo, index = mid, est >>>= 1, expectedModCount);
        }
        public void forEachRemaining(Consumer<? super K> action) { rest(KEYS, action); }
        public boolean tryAdvance(Consumer<? super K> action) { return advance(KEYS, action); }
        public int characteristics() {
            return (fence < 0 || est == map.size ? Spliterator.SIZED : 0) | Spliterator.DISTINCT;
        }
    }

    static final class ValueSpliterator<K,V> extends HashMapSpliterator<K,V> implements Spliterator<V> {
        ValueSpliterator(HashMap<K,V> m, int origin, int fence, int est, int expectedModCount) {
            super(m, origin, fence, est, expectedModCount);
        }
        public ValueSpliterator<K,V> trySplit() {
            int hi = getFence(), lo = index, mid = (lo + hi) >>> 1;
            return (lo >= mid || cell != ABSENT) ? null : new ValueSpliterator<>(map, lo, index = mid, est >>>= 1, expectedModCount);
        }
        public void forEachRemaining(Consumer<? super V> action) { rest(VALUES, action); }
        public boolean tryAdvance(Consumer<? super V> action) { return advance(VALUES, action); }
        public int characteristics() {
            return (fence < 0 || est == map.size ? Spliterator.SIZED : 0);
        }
    }

    static final class EntrySpliterator<K,V> extends HashMapSpliterator<K,V> implements Spliterator<Map.Entry<K,V>> {
        EntrySpliterator(HashMap<K,V> m, int origin, int fence, int est, int expectedModCount) {
            super(m, origin, fence, est, expectedModCount);
        }
        public EntrySpliterator<K,V> trySplit() {
            int hi = getFence(), lo = index, mid = (lo + hi) >>> 1;
            return (lo >= mid || cell != ABSENT) ? null : new EntrySpliterator<>(map, lo, index = mid, est >>>= 1, expectedModCount);
        }
        public void forEachRemaining(Consumer<? super Map.Entry<K,V>> action) { rest(ENTRIES, action); }
        public boolean tryAdvance(Consumer<? super Map.Entry<K,V>> action) { return advance(ENTRIES, action); }
        public int characteristics() {
            return (fence < 0 || est == map.size ? Spliterator.SIZED : 0) | Spliterator.DISTINCT;
        }
    }

    /* ---------------- Bins: java.util.HashMap's nodes and trees -------------- */

    static class Node<K,V> {
        final int hash;
        final K key;
        V value;
        Node<K,V> next;

        Node(int hash, K key, V value, Node<K,V> next) {
            this.hash = hash;
            this.key = key;
            this.value = value;
            this.next = next;
        }

        public final boolean equals(Object o) {
            return o instanceof Map.Entry<?, ?> e && Objects.equals(key, e.getKey()) && Objects.equals(value, e.getValue());
        }

        public final int hashCode() { return Objects.hashCode(key) ^ Objects.hashCode(value); }
    }

    static final class TreeNode<K,V> extends Node<K,V> {
        TreeNode<K,V> parent;  // red-black tree links
        TreeNode<K,V> left;
        TreeNode<K,V> right;
        TreeNode<K,V> prev;    // needed to unlink next upon deletion
        boolean red;
        TreeNode(int hash, K key, V val, Node<K,V> next) {
            super(hash, key, val, next);
        }

        /**
         * Returns root of tree containing this node.
         */
        final TreeNode<K,V> root() {
            for (TreeNode<K,V> r = this, p;;) {
                if ((p = r.parent) == null)
                    return r;
                r = p;
            }
        }

        /**
         * Ensures that the given root is the first node of its bin.
         */
        static <K,V> void moveRootToFront(Object[] tab, TreeNode<K,V> root) {
            int n;
            if (root != null && tab != null && (n = buckets(tab)) > 0) {
                int index = ((n - 1) & root.hash) << 1;
                TreeNode<K,V> first = (TreeNode<K,V>)tab[index];
                if (root != first) {
                    Node<K,V> rn;
                    tab[index] = root;
                    TreeNode<K,V> rp = root.prev;
                    if ((rn = root.next) != null)
                        ((TreeNode<K,V>)rn).prev = rp;
                    if (rp != null)
                        rp.next = rn;
                    if (first != null)
                        first.prev = root;
                    root.next = first;
                    root.prev = null;
                }
                assert checkInvariants(root);
            }
        }

        /**
         * Finds the node starting at root p with the given hash and key.
         * The kc argument caches comparableClassFor(key) upon first use
         * comparing keys.
         */
        final TreeNode<K,V> find(int h, Object k, Class<?> kc) {
            TreeNode<K,V> p = this;
            do {
                int ph, dir; K pk;
                TreeNode<K,V> pl = p.left, pr = p.right, q;
                if ((ph = p.hash) > h)
                    p = pl;
                else if (ph < h)
                    p = pr;
                else if ((pk = p.key) == k || (k != null && k.equals(pk)))
                    return p;
                else if (pl == null)
                    p = pr;
                else if (pr == null)
                    p = pl;
                else if ((kc != null ||
                          (kc = comparableClassFor(k)) != null) &&
                         (dir = compareComparables(kc, k, pk)) != 0)
                    p = (dir < 0) ? pl : pr;
                else if ((q = pr.find(h, k, kc)) != null)
                    return q;
                else
                    p = pl;
            } while (p != null);
            return null;
        }

        /**
         * Calls find for root node.
         */
        final TreeNode<K,V> getTreeNode(int h, Object k) {
            return ((parent != null) ? root() : this).find(h, k, null);
        }

        /**
         * Tie-breaking utility for ordering insertions when equal
         * hashCodes and non-comparable. We don't require a total
         * order, just a consistent insertion rule to maintain
         * equivalence across rebalancings. Tie-breaking further than
         * necessary simplifies testing a bit.
         */
        static int tieBreakOrder(Object a, Object b) {
            int d;
            if (a == null || b == null ||
                (d = a.getClass().getName().
                 compareTo(b.getClass().getName())) == 0)
                d = (System.identityHashCode(a) <= System.identityHashCode(b) ?
                     -1 : 1);
            return d;
        }

        /**
         * Forms tree of the nodes linked from this node.
         */
        final void treeify(Object[] tab) {
            TreeNode<K,V> root = null;
            for (TreeNode<K,V> x = this, next; x != null; x = next) {
                next = (TreeNode<K,V>)x.next;
                x.left = x.right = null;
                if (root == null) {
                    x.parent = null;
                    x.red = false;
                    root = x;
                }
                else {
                    K k = x.key;
                    int h = x.hash;
                    Class<?> kc = null;
                    for (TreeNode<K,V> p = root;;) {
                        int dir, ph;
                        K pk = p.key;
                        if ((ph = p.hash) > h)
                            dir = -1;
                        else if (ph < h)
                            dir = 1;
                        else if ((kc == null &&
                                  (kc = comparableClassFor(k)) == null) ||
                                 (dir = compareComparables(kc, k, pk)) == 0)
                            dir = tieBreakOrder(k, pk);

                        TreeNode<K,V> xp = p;
                        if ((p = (dir <= 0) ? p.left : p.right) == null) {
                            x.parent = xp;
                            if (dir <= 0)
                                xp.left = x;
                            else
                                xp.right = x;
                            root = balanceInsertion(root, x);
                            break;
                        }
                    }
                }
            }
            moveRootToFront(tab, root);
        }

        /**
         * Returns a list of non-TreeNodes replacing those linked from
         * this node.
         */
        final Node<K,V> untreeify() {
            Node<K,V> hd = null, tl = null;
            for (Node<K,V> q = this; q != null; q = q.next) {
                Node<K,V> p = new Node<>(q.hash, q.key, q.value, null);
                if (tl == null)
                    hd = p;
                else
                    tl.next = p;
                tl = p;
            }
            return hd;
        }

        /**
         * Tree version of putVal.
         */
        final TreeNode<K,V> putTreeVal(Object[] tab,
                                       int h, K k, V v) {
            Class<?> kc = null;
            boolean searched = false;
            TreeNode<K,V> root = (parent != null) ? root() : this;
            for (TreeNode<K,V> p = root;;) {
                int dir, ph; K pk;
                if ((ph = p.hash) > h)
                    dir = -1;
                else if (ph < h)
                    dir = 1;
                else if ((pk = p.key) == k || (k != null && k.equals(pk)))
                    return p;
                else if ((kc == null &&
                          (kc = comparableClassFor(k)) == null) ||
                         (dir = compareComparables(kc, k, pk)) == 0) {
                    if (!searched) {
                        TreeNode<K,V> q, ch;
                        searched = true;
                        if (((ch = p.left) != null &&
                             (q = ch.find(h, k, kc)) != null) ||
                            ((ch = p.right) != null &&
                             (q = ch.find(h, k, kc)) != null))
                            return q;
                    }
                    dir = tieBreakOrder(k, pk);
                }

                TreeNode<K,V> xp = p;
                if ((p = (dir <= 0) ? p.left : p.right) == null) {
                    Node<K,V> xpn = xp.next;
                    TreeNode<K,V> x = new TreeNode<>(h, k, v, xpn);
                    if (dir <= 0)
                        xp.left = x;
                    else
                        xp.right = x;
                    xp.next = x;
                    x.parent = x.prev = xp;
                    if (xpn != null)
                        ((TreeNode<K,V>)xpn).prev = x;
                    moveRootToFront(tab, balanceInsertion(root, x));
                    return null;
                }
            }
        }

        /**
         * Removes the given node, that must be present before this call.
         * This is messier than typical red-black deletion code because we
         * cannot swap the contents of an interior node with a leaf
         * successor that is pinned by "next" pointers that are accessible
         * independently during traversal. So instead we swap the tree
         * linkages. If the current tree appears to have too few nodes,
         * the bin is converted back to a plain bin. (The test triggers
         * somewhere between 2 and 6 nodes, depending on tree structure).
         */
        final void removeTreeNode(Object[] tab,
                                  boolean movable) {
            int n;
            if (tab == null || (n = buckets(tab)) == 0)
                return;
            int index = ((n - 1) & hash) << 1;
            TreeNode<K,V> first = (TreeNode<K,V>)tab[index], root = first, rl;
            TreeNode<K,V> succ = (TreeNode<K,V>)next, pred = prev;
            if (pred == null)
                tab[index] = first = succ;
            else
                pred.next = succ;
            if (succ != null)
                succ.prev = pred;
            if (first == null)
                return;
            if (root.parent != null)
                root = root.root();
            if (root == null
                || (movable
                    && (root.right == null
                        || (rl = root.left) == null
                        || rl.left == null))) {
                tab[index] = first.untreeify();  // too small
                return;
            }
            TreeNode<K,V> p = this, pl = left, pr = right, replacement;
            if (pl != null && pr != null) {
                TreeNode<K,V> s = pr, sl;
                while ((sl = s.left) != null) // find successor
                    s = sl;
                boolean c = s.red; s.red = p.red; p.red = c; // swap colors
                TreeNode<K,V> sr = s.right;
                TreeNode<K,V> pp = p.parent;
                if (s == pr) { // p was s's direct parent
                    p.parent = s;
                    s.right = p;
                }
                else {
                    TreeNode<K,V> sp = s.parent;
                    if ((p.parent = sp) != null) {
                        if (s == sp.left)
                            sp.left = p;
                        else
                            sp.right = p;
                    }
                    if ((s.right = pr) != null)
                        pr.parent = s;
                }
                p.left = null;
                if ((p.right = sr) != null)
                    sr.parent = p;
                if ((s.left = pl) != null)
                    pl.parent = s;
                if ((s.parent = pp) == null)
                    root = s;
                else if (p == pp.left)
                    pp.left = s;
                else
                    pp.right = s;
                if (sr != null)
                    replacement = sr;
                else
                    replacement = p;
            }
            else if (pl != null)
                replacement = pl;
            else if (pr != null)
                replacement = pr;
            else
                replacement = p;
            if (replacement != p) {
                TreeNode<K,V> pp = replacement.parent = p.parent;
                if (pp == null)
                    (root = replacement).red = false;
                else if (p == pp.left)
                    pp.left = replacement;
                else
                    pp.right = replacement;
                p.left = p.right = p.parent = null;
            }

            TreeNode<K,V> r = p.red ? root : balanceDeletion(root, replacement);

            if (replacement == p) {  // detach
                TreeNode<K,V> pp = p.parent;
                p.parent = null;
                if (pp != null) {
                    if (p == pp.left)
                        pp.left = null;
                    else if (p == pp.right)
                        pp.right = null;
                }
            }
            if (movable)
                moveRootToFront(tab, r);
        }

        /**
         * Splits nodes in a tree bin into lower and upper tree bins,
         * or untreeifies if now too small. Called only from resize;
         * see above discussion about split bits and indices.
         *
         * @param map the map, with its new table
         * @param tab cells of the new table
         * @param index the index of the table being split
         * @param bit the bit of hash to split on
         */
        final void split(HashMap<K,V> map, int index, int bit) {
            TreeNode<K,V> b = this;
            // Relink into lo and hi lists, preserving order
            TreeNode<K,V> loHead = null, loTail = null;
            TreeNode<K,V> hiHead = null, hiTail = null;
            int lc = 0, hc = 0;
            for (TreeNode<K,V> e = b, next; e != null; e = next) {
                next = (TreeNode<K,V>)e.next;
                e.next = null;
                if ((e.hash & bit) == 0) {
                    if ((e.prev = loTail) == null)
                        loHead = e;
                    else
                        loTail.next = e;
                    loTail = e;
                    ++lc;
                }
                else {
                    if ((e.prev = hiTail) == null)
                        hiHead = e;
                    else
                        hiTail.next = e;
                    hiTail = e;
                    ++hc;
                }
            }

            place(map, loHead, lc, hiHead != null, index);
            place(map, hiHead, hc, loHead != null, index + bit);
        }

        /** Puts one half of a split bin into the new table: as a tree, or as plain cells if it is small. */
        private static <K,V> void place(HashMap<K,V> map, TreeNode<K,V> head, int count, boolean retreeify, int index) {
            if (head == null)
                return;
            if (count <= UNTREEIFY_THRESHOLD)
                map.addAll(head);
            else {
                map.setBin(index, head);
                if (retreeify)
                    head.treeify(map.cells);
            }
        }

        /* ------------------------------------------------------------ */
        // Red-black tree methods, all adapted from CLR

        static <K,V> TreeNode<K,V> rotateLeft(TreeNode<K,V> root,
                                              TreeNode<K,V> p) {
            TreeNode<K,V> r, pp, rl;
            if (p != null && (r = p.right) != null) {
                if ((rl = p.right = r.left) != null)
                    rl.parent = p;
                if ((pp = r.parent = p.parent) == null)
                    (root = r).red = false;
                else if (pp.left == p)
                    pp.left = r;
                else
                    pp.right = r;
                r.left = p;
                p.parent = r;
            }
            return root;
        }

        static <K,V> TreeNode<K,V> rotateRight(TreeNode<K,V> root,
                                               TreeNode<K,V> p) {
            TreeNode<K,V> l, pp, lr;
            if (p != null && (l = p.left) != null) {
                if ((lr = p.left = l.right) != null)
                    lr.parent = p;
                if ((pp = l.parent = p.parent) == null)
                    (root = l).red = false;
                else if (pp.right == p)
                    pp.right = l;
                else
                    pp.left = l;
                l.right = p;
                p.parent = l;
            }
            return root;
        }

        static <K,V> TreeNode<K,V> balanceInsertion(TreeNode<K,V> root,
                                                    TreeNode<K,V> x) {
            x.red = true;
            for (TreeNode<K,V> xp, xpp, xppl, xppr;;) {
                if ((xp = x.parent) == null) {
                    x.red = false;
                    return x;
                }
                else if (!xp.red || (xpp = xp.parent) == null)
                    return root;
                if (xp == (xppl = xpp.left)) {
                    if ((xppr = xpp.right) != null && xppr.red) {
                        xppr.red = false;
                        xp.red = false;
                        xpp.red = true;
                        x = xpp;
                    }
                    else {
                        if (x == xp.right) {
                            root = rotateLeft(root, x = xp);
                            xpp = (xp = x.parent) == null ? null : xp.parent;
                        }
                        if (xp != null) {
                            xp.red = false;
                            if (xpp != null) {
                                xpp.red = true;
                                root = rotateRight(root, xpp);
                            }
                        }
                    }
                }
                else {
                    if (xppl != null && xppl.red) {
                        xppl.red = false;
                        xp.red = false;
                        xpp.red = true;
                        x = xpp;
                    }
                    else {
                        if (x == xp.left) {
                            root = rotateRight(root, x = xp);
                            xpp = (xp = x.parent) == null ? null : xp.parent;
                        }
                        if (xp != null) {
                            xp.red = false;
                            if (xpp != null) {
                                xpp.red = true;
                                root = rotateLeft(root, xpp);
                            }
                        }
                    }
                }
            }
        }

        static <K,V> TreeNode<K,V> balanceDeletion(TreeNode<K,V> root,
                                                   TreeNode<K,V> x) {
            for (TreeNode<K,V> xp, xpl, xpr;;) {
                if (x == null || x == root)
                    return root;
                else if ((xp = x.parent) == null) {
                    x.red = false;
                    return x;
                }
                else if (x.red) {
                    x.red = false;
                    return root;
                }
                else if ((xpl = xp.left) == x) {
                    if ((xpr = xp.right) != null && xpr.red) {
                        xpr.red = false;
                        xp.red = true;
                        root = rotateLeft(root, xp);
                        xpr = (xp = x.parent) == null ? null : xp.right;
                    }
                    if (xpr == null)
                        x = xp;
                    else {
                        TreeNode<K,V> sl = xpr.left, sr = xpr.right;
                        if ((sr == null || !sr.red) &&
                            (sl == null || !sl.red)) {
                            xpr.red = true;
                            x = xp;
                        }
                        else {
                            if (sr == null || !sr.red) {
                                if (sl != null)
                                    sl.red = false;
                                xpr.red = true;
                                root = rotateRight(root, xpr);
                                xpr = (xp = x.parent) == null ?
                                    null : xp.right;
                            }
                            if (xpr != null) {
                                xpr.red = (xp == null) ? false : xp.red;
                                if ((sr = xpr.right) != null)
                                    sr.red = false;
                            }
                            if (xp != null) {
                                xp.red = false;
                                root = rotateLeft(root, xp);
                            }
                            x = root;
                        }
                    }
                }
                else { // symmetric
                    if (xpl != null && xpl.red) {
                        xpl.red = false;
                        xp.red = true;
                        root = rotateRight(root, xp);
                        xpl = (xp = x.parent) == null ? null : xp.left;
                    }
                    if (xpl == null)
                        x = xp;
                    else {
                        TreeNode<K,V> sl = xpl.left, sr = xpl.right;
                        if ((sl == null || !sl.red) &&
                            (sr == null || !sr.red)) {
                            xpl.red = true;
                            x = xp;
                        }
                        else {
                            if (sl == null || !sl.red) {
                                if (sr != null)
                                    sr.red = false;
                                xpl.red = true;
                                root = rotateLeft(root, xpl);
                                xpl = (xp = x.parent) == null ?
                                    null : xp.left;
                            }
                            if (xpl != null) {
                                xpl.red = (xp == null) ? false : xp.red;
                                if ((sl = xpl.left) != null)
                                    sl.red = false;
                            }
                            if (xp != null) {
                                xp.red = false;
                                root = rotateRight(root, xp);
                            }
                            x = root;
                        }
                    }
                }
            }
        }

        /**
         * Recursive invariant check
         */
        static <K,V> boolean checkInvariants(TreeNode<K,V> t) {
            TreeNode<K,V> tp = t.parent, tl = t.left, tr = t.right,
                tb = t.prev, tn = (TreeNode<K,V>)t.next;
            if (tb != null && tb.next != t)
                return false;
            if (tn != null && tn.prev != t)
                return false;
            if (tp != null && t != tp.left && t != tp.right)
                return false;
            if (tl != null && (tl.parent != t || tl.hash > t.hash))
                return false;
            if (tr != null && (tr.parent != t || tr.hash < t.hash))
                return false;
            if (t.red && tl != null && tl.red && tr != null && tr.red)
                return false;
            if (tl != null && !checkInvariants(tl))
                return false;
            if (tr != null && !checkInvariants(tr))
                return false;
            return true;
        }
    }

}
