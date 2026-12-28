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
 * Mappings live in the cells of two arrays:
 * <pre>
 *   cells[2c], cells[2c+1]   key and value of cell c
 *   meta[c]                  link (upper 32 bits) and spread hash (lower 32 bits) of cell c
 *       meta == 0            empty cell
 *       link == 1            occupied, last in its chain
 *       link >= 2            occupied, chain continues in cell link-2
 * </pre>
 * The mappings of a bucket form a chain, as in java.util.HashMap. There are three kinds of table, told apart by meta.length:
 *
 * <h3>Large tables (meta.length > 16)</h3>
 * The first P cells (P = capacity, a power of two) are the <b>home cells</b>: the first mapping of bucket b is always in cell b. So the
 * addresses of the metadata and of the key/value both follow from the hash alone, and the CPU can load them in parallel; java.util.HashMap
 * must load the table slot before it knows where the node is. Further mappings of a bucket are in the <b>overflow cells</b> behind the home
 * cells, which are handed out in sequence. There are fewer overflow than home cells, so P is the highest bit of meta.length.
 * The last long of meta is no cell but a header: first unused overflow cell of the free list (upper half, 0 if none) and
 * index of the first overflow cell never used (lower half). Unused overflow cells in the free list have negative metadata and link to the next.
 * <p>If the metadata of a home cell is {@link #BIN}, the bucket is a "bin": a java.util.HashMap-style list or tree of Nodes, headed by
 * cells[2b]. Bins are used where cells do not work: chains that java.util.HashMap would turn into trees, and buckets that find no
 * overflow cell (load factor above about 1.8, or tables beyond {@link #MAX_CELLS}). TreeNode is java.util.HashMap's code.
 *
 * <h3>Small tables (meta.length 2 to 16): capacity up to 16 and at most 13 mappings</h3>
 * There is no cell 0. meta[0] is the index instead: 4 bits for each of the 16 values of (hash &amp; 15), 0 if the bucket is empty, else its
 * first cell. (Close to meta.length, because they are read together.) If the capacity is less than 16, the bits of a bucket are repeated for all
 * hash values that fall into it, so that lookups need not know the capacity. It is encoded in cells.length = 2 * meta.length + s,
 * capacity = 16 >> s. Mappings are in any cells, usually 1 to size. A small table grows by copying; its index stays valid.
 *
 * <h3>Lists (meta.length 1): capacity up to 8, but a load factor that allows more than 13 mappings</h3>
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
    /** Largest meta.length of a small table. */
    static final int SMALL = 16;
    /** Most mappings in a small table. */
    static final int SMALL_CELLS = 13;

    static final long HASH = 0xFFFFFFFFL;
    static final long END = 1L << 32;
    static final long BIN = 3L << 62;
    /** Marks an unused overflow cell. */
    static final long FREE = 1L << 63;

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
    static int mask(long[] mt) {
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

    /** The bits for code (0 to 15) in the index of a small table with these arrays, at the bucket of h. */
    private static long indexBits(long code, int h, long[] mt, Object[] t) {
        int s = t.length - (mt.length << 1);
        return s == 0 ? code << (h << 2) : (code * REPEAT[s]) << ((h & ((16 >> s) - 1)) << 2);
    }

    private static final long[] REPEAT = {1, 0x100000001L, 0x1000100010001L, 0x101010101010101L, 0x1111111111111111L};

    /* ---------------- Fields -------------- */

    transient long[] meta;
    transient Object[] cells;
    transient Set<Map.Entry<K,V>> entrySet;
    transient Set<K> keySetView;       //@research (AbstractMap's fields are not accessible outside java.util)
    transient Collection<V> valuesView; //@research
    transient int size;
    transient int modCount;
    /** Same meaning as in java.util.HashMap: next size at which to resize, or the initial capacity while no table is allocated. */
    int threshold;
    /** Final in java.util.HashMap; not here, so that readObject needs no Unsafe. */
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
                double dt = Math.ceil(s / (double)loadFactor);
                int t = ((dt < (double)MAXIMUM_CAPACITY) ? (int)dt : MAXIMUM_CAPACITY);
                if (t > threshold)
                    threshold = tableSizeFor(t);
                if (unpublished && m.getClass() == HashMap.class && copyTable((HashMap<?,?>)m))
                    return;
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
     * Copies the arrays of o if inserting its mappings one by one would lead to the same table. That is not so if the capacity or load factor
     * differ, or if keys have been modified since they were inserted; so like java.util.HashMap, this calls hashCode for every key.
     * Leaves bins, and different keys with equal hashes (which may have become equal), to the normal way. False if nothing was done.
     */
    private boolean copyTable(HashMap<?,?> o) {
        long[] mt = o.meta;
        Object[] t = o.cells;
        int cap = capacity(), n = o.size;
        if (mt == null || mt.length == 1 || o.capacity() != cap || o.loadFactor != loadFactor)
            return false;
        for (int base = 0; base < cap; base += 64)
            for (long bits = occupied(mt, base, cap); bits != 0; bits &= bits - 1) {
                int b = firstCell(mt, base + Long.numberOfTrailingZeros(bits));
                if (b < 0)
                    return false;
                for (int c = b; c >= 0; c = nextCell(mt, c)) {
                    int h = (int)mt[c];
                    if (hash(t[c << 1]) != h)
                        return false;
                    for (int d = b; d != c; d = nextCell(mt, d))
                        if ((int)mt[d] == h)
                            return false;
                }
            }
        if (o.meta != mt || o.size != n)
            return false;
        cells = t.clone();
        meta = mt.clone();
        threshold = thresholdFor(cap);
        size = n;
        ++modCount;
        return true;
    }

    private int thresholdFor(int cap) {
        float ft = (float)cap * loadFactor;
        return ft < (float)MAXIMUM_CAPACITY ? (int)ft : Integer.MAX_VALUE;
    }

    /** Length java.util.HashMap's table has or would have. */
    final int capacity() {
        long[] mt = meta;
        if (mt == null)
            return (threshold > 0) ? threshold : DEFAULT_INITIAL_CAPACITY;
        int n = mt.length;
        return n > SMALL ? mask(mt) + 1 : n == 1 ? cells.length >> 1 : 16 >> (cells.length - (n << 1));
    }

    public int size() { return size; }

    public boolean isEmpty() { return size == 0; }

    /* ---------------- Lookup -------------- */

    public V get(Object key) {
        long[] mt = meta;
        if (mt == null)
            return null;
        Object[] t = cells;
        int h = hash(key), n = mt.length;
        if (n <= SMALL) {
            for (int c = (int)(mt[0] >>> (h << 2)) & 15; c > 0; ) {
                long m = mt[c];
                if ((int)m == h) {
                    Object k = t[c << 1];
                    if (k == key || (key != null && key.equals(k)))
                        return (V)t[(c << 1) + 1];
                }
                c = (int)(m >>> 32) - 2;
            }
            return n == 1 ? binValue(h, key) : null;
        }
        int c = h & mask(mt);
        long m = mt[c];
        do {
            if ((int)m == h) {
                Object k = t[c << 1];
                if ((k == key || (key != null && key.equals(k))) && m > 0)
                    return (V)t[(c << 1) + 1];
            }
            if ((c = (int)(m >>> 32) - 2) < 0)
                return m < 0 ? binValue(h, key) : null;
            m = mt[c];
        } while (true);
    }

    private V binValue(int h, Object key) {
        Node<K,V> e = binNode(h, key);
        return e == null ? null : e.value;
    }

    /** Cell of the mapping for key, or ABSENT, or IN_BIN if {@link #binNode} must be asked. The table must be allocated. */
    final int find(int h, Object key) {
        long[] mt = meta;
        Object[] t = cells;
        int n = mt.length;
        if (n <= SMALL) {
            for (int c = (int)(mt[0] >>> (h << 2)) & 15; c > 0; ) {
                long m = mt[c];
                if ((int)m == h) {
                    Object k = t[c << 1];
                    if (k == key || (key != null && key.equals(k)))
                        return c;
                }
                c = (int)(m >>> 32) - 2;
            }
            return n == 1 ? IN_BIN : ABSENT;
        }
        int c = h & mask(mt);
        long m = mt[c];
        do {
            if ((int)m == h) {
                Object k = t[c << 1];
                if ((k == key || (key != null && key.equals(k))) && m > 0)
                    return c;
            }
            if ((c = (int)(m >>> 32) - 2) < 0)
                return m < 0 ? IN_BIN : ABSENT;
            m = mt[c];
        } while (true);
    }

    /** Node of key in the bin at bucket b, or null. */
    static <K,V> Node<K,V> binNode(Object[] t, int b, int h, Object key) {
        Node<K,V> e = (Node<K,V>)t[b << 1];
        if (e instanceof TreeNode)
            return ((TreeNode<K,V>)e).getTreeNode(h, key);
        for (; e != null; e = e.next) {
            Object k;
            if (e.hash == h && ((k = e.key) == key || (key != null && key.equals(k))))
                return e;
        }
        return null;
    }

    final Node<K,V> binNode(int h, Object key) {
        return binNode(cells, h & (buckets(cells) - 1), h, key);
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
        Node<K,V> e;
        return (c == IN_BIN && (e = binNode(h, key)) != null) ? e.value : defaultValue;
    }

    /* ---------------- Insertion -------------- */

    public V put(K key, V value) {
        return putVal(hash(key), key, value, false);
    }

    final V putVal(int h, K key, V value, boolean onlyIfAbsent) {
        long[] mt = meta;
        if (mt == null) {
            resize();
            mt = meta;
        }
        Object[] t = cells;
        int len = mt.length, c, last = ABSENT, n = 0; // n: length of the chain
        c = (len > SMALL) ? h & mask(mt) : smallHead(mt, h);
        long m = 0;
        while (c >= 0 && (m = mt[c]) > 0) {
            if ((int)m == h) {
                Object k = t[c << 1];
                if (k == key || (key != null && key.equals(k))) {
                    V old = (V)t[(c << 1) + 1];
                    if (!onlyIfAbsent || old == null)
                        t[(c << 1) + 1] = value;
                    return old;
                }
            }
            ++n;
            last = c;
            c = (int)(m >>> 32) - 2;
        }
        if (m < 0 || len == 1)
            return putInBin(h, key, value, onlyIfAbsent);
        ++modCount;
        if (++size > threshold || n >= TREEIFY_THRESHOLD)
            addAndGrow(h, last, n, key, value);
        else if (len <= SMALL)
            addSmall(h, last, size - 1, key, value);
        else if (n == 0)
            set(mt, t, c, END | (h & HASH), key, value);
        else
            append(last, h, key, value);
        return null;
    }

    /** The end of putVal if the table or the chain, whose length is n, becomes too long. */
    private void addAndGrow(int h, int last, int n, K key, V value) {
        if (n < TREEIFY_THRESHOLD) {
            // java.util.HashMap inserts and then resizes. Growing first gives the same table and saves moving the new mapping.
            resize();
            add(h, key, value);
            return;
        }
        if (meta.length <= SMALL)
            addSmall(h, last, size - 1, key, value);
        else
            append(last, h, key, value);
        // The 9th mapping of a chain: java.util.HashMap doubles small tables and turns the chain into a tree in others.
        treeifyBin(h);
        if (size > threshold)
            resize();
    }

    /** Fills cell c. The metadata is written last, and lookups read it first: see "Races" in docs/design/03-overflow-cells.md. */
    static void set(long[] mt, Object[] t, int c, long m, Object key, Object value) {
        t[c << 1] = key;
        t[(c << 1) + 1] = value;
        mt[c] = m;
    }

    /** Adds a mapping known to be absent at the end of its bucket. Does not touch size and modCount. */
    private void add(int h, K key, V value) {
        long[] mt = meta;
        int len = mt.length, last = ABSENT, c;
        if (len > SMALL) {
            long m = mt[c = h & mask(mt)];
            if (m == 0) {
                set(mt, cells, c, END | (h & HASH), key, value);
                return;
            }
            if (m > 0) {
                do {
                    last = c;
                } while ((c = (int)(mt[c] >>> 32) - 2) >= 0);
                append(last, h, key, value);
                return;
            }
        }
        else if (len > 1) {
            for (c = smallHead(mt, h); c >= 0; c = nextCell(mt, c))
                last = c;
            for (c = 1; c < len && mt[c] != 0; ) // there are no holes yet
                ++c;
            addSmall(h, last, c - 1, key, value);
            return;
        }
        Object[] t = cells;
        Node<K,V> x = new Node<>(h, key, value, null), e = (Node<K,V>)t[c = (h & (buckets(t) - 1)) << 1];
        if (e == null)
            t[c] = x;
        else {
            while (e.next != null)
                e = e.next;
            e.next = x;
        }
    }

    /** Puts a mapping into a small table with n mappings, at the end of its bucket, whose last cell is given (ABSENT if empty). */
    private void addSmall(int h, int last, int n, K key, V value) {
        int c = smallCell(n);
        long[] mt = meta;
        Object[] t = cells;
        set(mt, t, c, END | (h & HASH), key, value);
        if (last >= 0)
            mt[last] = (mt[last] & HASH) | ((c + 2L) << 32);
        else
            mt[0] |= indexBits(c, h, mt, t);
    }

    /** An empty cell of a small table with n mappings. */
    private int smallCell(int n) {
        long[] mt = meta;
        int c = n + 1;
        if (c == mt.length)
            growSmall();
        else if (mt[c] != 0) { // there are holes
            c = 1;
            while (mt[c] != 0)
                ++c;
        }
        return c;
    }

    /** More cells for a small table that is full. */
    private void growSmall() {
        long[] om = meta, mt;
        Object[] ot = cells, t;
        if (om.length == 5 && ot.length == 10) { // the usual case, with constant sizes for the compiler
            mt = new long[SMALL_CELLS + 1];
            System.arraycopy(om, 0, mt, 0, 5);
            t = new Object[(SMALL_CELLS + 1) << 1];
            System.arraycopy(ot, 0, t, 0, 10);
        }
        else {
            int n = om.length, s = ot.length - (n << 1), nn = ((s == 0 || n > 7) ? SMALL_CELLS : 7) + 1;
            mt = new long[nn];
            System.arraycopy(om, 0, mt, 0, n);
            t = new Object[(nn << 1) + s];
            System.arraycopy(ot, 0, t, 0, n << 1);
        }
        cells = t;
        meta = mt;
    }

    /** Appends a mapping to the chain with this last cell, in a large table. */
    private void append(int last, int h, K key, V value) {
        int f = overflowCell();
        if (f != ABSENT) {
            long[] mt = meta;
            set(mt, cells, f, END | (h & HASH), key, value);
            mt[last] = (mt[last] & HASH) | ((f + 2L) << 32);
        }
        else
            binForChain(h & mask(meta), new Node<>(h, key, value, null));
    }

    /**
     * Takes an overflow cell of a large table; the caller must fill it. ABSENT if there is none left and there cannot be more.
     * May replace the arrays by longer ones, but does not move anything to another cell.
     */
    private int overflowCell() {
        long[] mt = meta;
        int e = mt.length - 1;
        long hd = mt[e];
        int f = (int)(hd >>> 32);
        if (f != 0)
            mt[e] = (mt[f] & ~FREE) | (hd & HASH); // the next unused cell becomes the first
        else if ((f = (int)hd) != e)
            mt[e] = hd + 1;
        else
            return moreOverflowCells();
        return f;
    }

    private int moreOverflowCells() {
        long[] om = meta;
        int p = mask(om) + 1, e = om.length - 1, c = p + Math.min(p - 2, (e - p) << 1);
        if (c == e)
            return ABSENT;
        long[] mt = Arrays.copyOf(om, c + 1);
        mt[e] = 0;
        mt[c] = e + 1L;
        cells = Arrays.copyOf(cells, c << 1); // cells before meta, as in allocate
        meta = mt;
        return e;
    }

    /** Empties overflow cell c. */
    private static void release(long[] mt, Object[] t, int c) {
        int e = mt.length - 1;
        long hd = mt[e];
        set(mt, t, c, FREE | (hd & ~HASH), null, null);
        mt[e] = ((long)c << 32) | (hd & HASH);
    }

    /** Inserts at the front of the bucket, as java.util.HashMap's compute methods do. The key must be absent, the bucket no tree. */
    private void addFirst(int h, K key, V value) {
        long[] mt = meta;
        Object[] t = cells;
        int len = mt.length, n = 0, b;
        if (len > SMALL) {
            long m = mt[b = h & mask(mt)];
            if (m == 0) {
                set(mt, t, b, END | (h & HASH), key, value);
                return;
            }
            if (m > 0) {
                for (int c = b; c >= 0; c = nextCell(mt, c))
                    ++n;
                int f = overflowCell();
                if (f != ABSENT) {
                    mt = meta;
                    t = cells;
                    set(mt, t, f, m, t[b << 1], t[(b << 1) + 1]);
                    set(mt, t, b, ((f + 2L) << 32) | (h & HASH), key, value);
                    if (n >= TREEIFY_THRESHOLD - 1)
                        treeifyBin(h);
                    return;
                }
                binForChain(b, null);
                n = 0;
            }
        }
        else if (len > 1) {
            int first = smallHead(mt, h), c = smallCell(size);
            for (int i = first; i >= 0; i = nextCell(mt, i))
                ++n;
            mt = meta;
            t = cells;
            set(mt, t, c, ((first + 2L) << 32) | (h & HASH), key, value);
            mt[0] ^= indexBits(Math.max(first, 0) ^ c, h, mt, t);
            if (n >= TREEIFY_THRESHOLD - 1)
                treeifyBin(h);
            return;
        }
        b = h & (buckets(t) - 1);
        Node<K,V> first = (Node<K,V>)t[b << 1];
        for (Node<K,V> e = first; e != null; e = e.next)
            ++n;
        t[b << 1] = new Node<>(h, key, value, first);
        if (n >= TREEIFY_THRESHOLD - 1)
            treeifyBin(h);
    }

    /* ---------------- Bins -------------- */

    /** Turns the chain of bucket b of a large table into a list of nodes, followed by extra if not null. */
    private void binForChain(int b, Node<K,V> extra) {
        long[] mt = meta;
        Object[] t = cells;
        Node<K,V> hd = null, tl = null;
        for (int c = b; c >= 0; ) {
            int next = nextCell(mt, c);
            Node<K,V> e = new Node<>((int)mt[c], (K)t[c << 1], (V)t[(c << 1) + 1], null);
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
        set(mt, t, b, BIN, hd, null);
    }

    private V putInBin(int h, K key, V value, boolean onlyIfAbsent) {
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
        if (meta[b] > 0)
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
        long[] mt;
        if (cap == DEFAULT_INITIAL_CAPACITY && threshold < SMALL_CELLS) { // the usual case, with constant sizes for the compiler
            cells = new Object[10];
            mt = new long[5];
        }
        else if (cap < DEFAULT_INITIAL_CAPACITY) {
            if (threshold < SMALL_CELLS) {
                int n = (cap <= 2 ? 2 : 4) + 1;
                cells = new Object[(n << 1) + Integer.numberOfTrailingZeros(16 / cap)];
                mt = new long[n];
            }
            else {
                cells = new Object[cap << 1];
                mt = new long[1];
            }
        }
        else {
            int c = cap + overflowCells(cap);
            cells = new Object[c << 1]; // before meta, and lookups read meta first: see "Races" in docs/design/03-overflow-cells.md
            mt = new long[c + 1];
            mt[c] = cap;
        }
        meta = mt;
    }

    /** Moves everything to a table with a larger capacity, keeping the order within every bucket. */
    private void rehash(int oldCap, int cap) {
        long[] om = meta;
        Object[] ot = cells;
        allocate(cap);
        if (om.length <= SMALL) {
            rehashSmall(om, ot, oldCap);
            return;
        }
        // Whether a cell is occupied and whether its chain continues are coin tosses for the branch predictor. So collect the answers for
        // a group of cells in bit masks without branching, and then loop over the bits.
        int mask = cap - 1;
        for (int g = 0; g < oldCap; g += 64) {
            long first = 0, more = 0;
            for (int i = Math.min(63, oldCap - 1); i >= 0; i--) {
                long l = om[g + i] >>> 32;
                first = (first << 1) | (-l >>> 63);
                more = (more << 1) | ((1 - l) >>> 63);
            }
            long[] mt = meta; // here, because add may have replaced them by longer ones
            Object[] t = cells;
            // The first mapping of a bucket is also the first of its new bucket, and all other mappings of that come from the same old bucket.
            for (; first != 0; first &= first - 1) {
                int b = g + Long.numberOfTrailingZeros(first);
                long m = om[b];
                if (m > 0) {
                    int c = (int)m & mask;
                    t[c << 1] = ot[b << 1];
                    t[(c << 1) + 1] = ot[(b << 1) + 1];
                    mt[c] = END | (m & HASH);
                }
            }
            for (; more != 0; more &= more - 1) {
                int b = g + Long.numberOfTrailingZeros(more);
                if (om[b] < 0) {
                    Node<K,V> e = (Node<K,V>)ot[b << 1];
                    if (e instanceof TreeNode) {
                        if (e.next == null) // java.util.HashMap moves a lone node as it is, so this stays a tree
                            set(meta, cells, e.hash & mask, BIN, e, null);
                        else
                            ((TreeNode<K,V>)e).split(this, b, oldCap);
                    }
                    else
                        addAll(e);
                }
                else
                    for (int c = b; (c = nextCell(om, c)) >= 0; )
                        add((int)om[c], (K)ot[c << 1], (V)ot[(c << 1) + 1]);
            }
        }
    }

    /** Moves everything from a small table or a table of lists to the new one, which is empty. */
    private void rehashSmall(long[] om, Object[] ot, int oldCap) {
        if (om.length == 1) {
            for (int b = 0; b < oldCap; b++)
                addAll((Node<K,V>)ot[b << 1]);
            return;
        }
        long[] mt = meta;
        long more = 0; // buckets with more than one mapping
        if (mt.length <= SMALL)
            more = occupied(om, 0, oldCap);
        else { // see rehash
            Object[] t = cells;
            int mask = mask(mt);
            for (long first = occupied(om, 0, oldCap); first != 0; first &= first - 1) {
                int b = Long.numberOfTrailingZeros(first), c = (int)(om[0] >>> (b << 2)) & 15;
                long m = om[c];
                int d = (int)m & mask;
                t[d << 1] = ot[c << 1];
                t[(d << 1) + 1] = ot[(c << 1) + 1];
                mt[d] = END | (m & HASH);
                more |= ((1 - (m >>> 32)) >>> 63) << b;
            }
        }
        for (; more != 0; more &= more - 1) {
            int c = smallHead(om, Long.numberOfTrailingZeros(more));
            if (mt.length > SMALL)
                c = nextCell(om, c);
            for (; c >= 0; c = nextCell(om, c))
                add((int)om[c], (K)ot[c << 1], (V)ot[(c << 1) + 1]);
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
            removeCell(c);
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
            removeCell(c);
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
     * Empties cell c. If it is a home cell whose chain continues, the next mapping moves to c.
     * @return the cell which that mapping came from, or ABSENT
     */
    final int removeCell(int c) {
        ++modCount;
        --size;
        long[] mt = meta;
        Object[] t = cells;
        if (mt.length > SMALL)
            return removeLarge(mt, t, c);
        long m = mt[c];
        int h = (int)m, b = smallHead(mt, h), next = (int)(m >>> 32) - 2;
        if (b == c)
            mt[0] ^= indexBits(c ^ Math.max(next, 0), h, mt, t);
        else {
            int p = previousCell(mt, b, c);
            mt[p] = (mt[p] & HASH) | (m & ~HASH);
        }
        set(mt, t, c, 0L, null, null);
        return ABSENT;
    }

    private static int removeLarge(long[] mt, Object[] t, int c) {
        long m = mt[c];
        int b = (int)m & mask(mt), l = (int)(m >>> 32) - 2;
        if (b != c) {
            int p = previousCell(mt, b, c);
            mt[p] = (mt[p] & HASH) | (m & ~HASH);
            release(mt, t, c);
        }
        else if (l >= 0) {
            set(mt, t, c, mt[l], t[l << 1], t[(l << 1) + 1]);
            release(mt, t, l);
            return l;
        }
        else
            set(mt, t, c, 0L, null, null);
        return ABSENT;
    }

    /** The cell before c in the chain that starts at b. */
    private static int previousCell(long[] mt, int b, int c) {
        for (int n; (n = (int)(mt[b] >>> 32) - 2) != c; )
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
        if (t[b << 1] == null && meta.length > 1)
            meta[b] = 0;
        ++modCount;
        --size;
    }

    public void clear() {
        modCount++;
        if (meta != null && size > 0) {
            long[] mt = meta;
            int e = mt.length - 1, used = (e >= SMALL) ? (int)mt[e] : e + 1;
            size = 0;
            Arrays.fill(mt, 0, used, 0L);
            Arrays.fill(cells, 0, e >= SMALL ? used << 1 : cells.length, null);
            if (e >= SMALL)
                mt[e] = mask(mt) + 1;
        }
    }

    public void putAll(Map<? extends K, ? extends V> m) {
        putMapEntries(m, false);
    }

    /* ---------------- Traversal -------------- */

    /** First cell of the bucket of h in a small table, or ABSENT. */
    private static int smallHead(long[] mt, int h) {
        int c = (int)(mt[0] >>> (h << 2)) & 15;
        return c == 0 ? ABSENT : c;
    }

    /** First cell of bucket b, or ABSENT if it is empty, or IN_BIN if it is a bin; that may be null in a table of lists. */
    static int firstCell(long[] mt, int b) {
        int n = mt.length;
        if (n > SMALL) {
            long m = mt[b];
            return m > 0 ? b : m == 0 ? ABSENT : IN_BIN;
        }
        return n == 1 ? IN_BIN : smallHead(mt, b);
    }

    /** The cell after c in its chain, or ABSENT. Also ABSENT if c has been emptied. */
    static int nextCell(long[] mt, int c) {
        return Math.max((int)(mt[c] >>> 32) - 2, ABSENT);
    }

    /**
     * A bit mask of the buckets that are not empty, among from (a multiple of 64) to from + 63, for a table with this capacity.
     * Whether a bucket is empty is a coin toss for the branch predictor, so there are no branches on it. In a table of lists, all bits are set.
     */
    static long occupied(long[] mt, int from, int cap) {
        int n = mt.length;
        if (n > SMALL)
            return occupiedHomes(mt, from, cap);
        long x = mt[0];
        if (n == 1)
            x = -1L;
        x |= x >>> 1;
        x = (x | x >>> 2) & 0x1111111111111111L;
        x = (x | x >>> 3) & 0x0303030303030303L;
        x = (x | x >>> 6) & 0x000F000F000F000FL;
        x = (x | x >>> 12) & 0x000000FF000000FFL;
        return (x | x >>> 24) & ((1L << cap) - 1);
    }

    private static long occupiedHomes(long[] mt, int from, int cap) {
        long w = 0;
        for (int b = Math.min(from + 64, cap); --b >= from; )
            w = (w << 1) | (-(mt[b] >>> 32) >>> 63);
        return w;
    }

    static <K,V> Node<K,V> firstNode(Object[] t, int b) {
        return (Node<K,V>)t[b << 1];
    }

    /** Finds the mapping whose key is the given object, without calling equals. Used to follow mappings that were moved. */
    final int findSame(int h, Object key) {
        long[] mt = meta;
        if (mt == null)
            return ABSENT;
        Object[] t = cells;
        int c = firstCell(mt, mt.length > SMALL ? h & mask(mt) : h);
        while (c >= 0 && ((int)mt[c] != h || t[c << 1] != key))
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
                long[] mt = meta;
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
     * Visits the mapping in cell c or node e (unless c is ABSENT), the rest of its bucket, and then the buckets b to hi - 1.
     * The callers check for concurrent modification afterwards, as java.util.HashMap does. If the function makes the table grow, the
     * traversal ends with the current bucket: java.util.HashMap empties the old table, which it is traversing.
     */
    final void traverse(int what, Object f, int b, int hi, int c, Node<K,V> e) {
        long[] mt = meta;
        Object[] t = cells;
        int mc = modCount, cap = capacity(), base = b & ~63;
        long bits = (b < hi) ? occupied(mt, base, cap) & (-1L << b) : 0; // buckets still to visit, of the 64 from base on
        for (;;) {
            while (c != ABSENT) {
                Position<K,V> p;
                if (c >= 0) {
                    int h = (int)mt[c], n = nextCell(mt, c), nh = 0;
                    K k = (K)t[c << 1];
                    Object nk = null;
                    if (n >= 0) {
                        nh = (int)mt[n];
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
                    if (meta == mt) {
                        if (modCount != mc) {
                            mc = modCount;
                            if (b < hi)
                                bits = occupied(mt, base, cap) & (-2L << b);
                        }
                        if ((e = e.next) == null)
                            c = ABSENT;
                        continue;
                    }
                    p = after(h, e.key, false, 0, null);
                }
                mt = meta;
                t = cells;
                mc = modCount;
                c = p.cell;
                e = p.node;
                if (capacity() != cap)
                    hi = 0;
                else if (b < hi)
                    bits = occupied(mt, base, cap) & (-2L << b);
            }
            while (bits == 0 && (base += 64) < hi)
                bits = occupied(mt, base, cap);
            if (bits == 0 || (b = base + Long.numberOfTrailingZeros(bits)) >= hi)
                break;
            bits &= bits - 1;
            if ((c = firstCell(mt, b)) == IN_BIN && (e = firstNode(t, b)) == null)
                c = ABSENT;
        }
    }

    /** A place in the table: a cell, or IN_BIN and a node, or ABSENT. */
    record Position<K,V>(int cell, Node<K,V> node) {}

    final Position<K,V> positionOf(int h, Object key) {
        int c = findSame(h, key);
        Node<K,V> e = (c == IN_BIN) ? findSameNode(h, key) : null;
        return new Position<>((c == IN_BIN && e == null) ? ABSENT : c, e);
    }

    /** The map was changed. Finds the mapping that now follows k in its bucket, or if k is gone, the one that followed it before (nk, if more). */
    private Position<K,V> after(int h, Object k, boolean more, int nh, Object nk) {
        Position<K,V> p = positionOf(h, k);
        if (p.cell >= 0)
            return new Position<>(nextCell(meta, p.cell), null);
        if (p.cell == IN_BIN)
            return new Position<>(p.node.next == null ? ABSENT : IN_BIN, p.node.next);
        return more ? positionOf(nh, nk) : p;
    }

    /** Visits everything, then reports a concurrent modification if there was one. */
    private void traverseAll(int what, Object f) {
        if (f == null)
            throw new NullPointerException();
        if (size > 0 && meta != null) {
            int mc = modCount;
            traverse(what, f, 0, capacity(), ABSENT, null);
            if (modCount != mc)
                throw new ConcurrentModificationException();
        }
    }

    public boolean containsValue(Object value) {
        long[] mt = meta;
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
        long[] mt = meta;
        if (size > 0 && mt != null) {
            Object[] t = cells;
            int cap = capacity(), i = 0;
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
                return Objects.equals(cells[c << 1], key) && Objects.equals(cells[(c << 1) + 1], e.getValue());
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

    /** Inserts a mapping that compute, computeIfAbsent or merge found to be absent. The table grows on the next such call, not now. */
    private void insertComputed(int h, K key, V value) {
        long[] mt = meta;
        Object[] t = cells;
        int b;
        if (mt.length > SMALL && mt[b = h & mask(mt)] < 0 && t[b << 1] instanceof TreeNode<?,?> r)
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
        else if (c == IN_BIN && (e = binNode(h, key)) != null && e.value != null)
            return e.value;
        int mc = modCount;
        V v = mappingFunction.apply(key);
        if (mc != modCount)
            throw new ConcurrentModificationException();
        if (v == null)
            return null;
        if (c >= 0)
            cells[(c << 1) + 1] = v;
        else if (e != null)
            e.value = v;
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
        Object k = null;
        if (c >= 0) {
            k = cells[c << 1];
            old = (V)cells[(c << 1) + 1];
        }
        else if (c == IN_BIN && (e = binNode(h, key)) != null)
            old = e.value;
        else
            return null;
        if (old == null)
            return null;
        int mc = modCount;
        long[] mt = meta;
        V v = remappingFunction.apply(key, old);
        if (mc != modCount)
            throw new ConcurrentModificationException();
        if (v == null)
            removeKey(hash(key), key, null, false);
        else if (meta != mt) // the function made the table grow, which is possible without a modCount change
            setSame(h, e != null ? e.key : k, v);
        else if (e != null)
            e.value = v;
        else
            cells[(c << 1) + 1] = v;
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
        Node<K,V> e = (c == IN_BIN) ? binNode(h, key) : null;
        V old = (c >= 0) ? (V)cells[(c << 1) + 1] : (e != null) ? e.value : null;
        int mc = modCount;
        V v = remappingFunction.apply(key, old);
        if (mc != modCount)
            throw new ConcurrentModificationException();
        if (c >= 0 || e != null) {
            if (v == null)
                removeKey(h, key, null, false);
            else if (e != null)
                e.value = v;
            else
                cells[(c << 1) + 1] = v;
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
        Node<K,V> e = (c == IN_BIN) ? binNode(h, key) : null;
        if (c < 0 && e == null) {
            insertComputed(h, key, value);
            return value;
        }
        V old = (c >= 0) ? (V)cells[(c << 1) + 1] : e.value, v = value;
        if (old != null) {
            int mc = modCount;
            v = remappingFunction.apply(old, value);
            if (mc != modCount)
                throw new ConcurrentModificationException();
        }
        if (v == null)
            removeKey(h, key, null, false);
        else if (e != null)
            e.value = v;
        else
            cells[(c << 1) + 1] = v;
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
        result.putMapEntries(this, true);
        return result;
    }

    final float loadFactor() { return loadFactor; }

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
    private void writeObject(java.io.ObjectOutputStream s) throws IOException {
        int buckets = capacity();
        s.defaultWriteObject();
        s.writeInt(buckets);
        s.writeInt(size);
        if (size > 0) {
            Object[] ks = toArray(new Object[size], 0), vs = toArray(new Object[size], 1);
            for (int i = 0; i < ks.length; i++) {
                s.writeObject(ks[i]);
                s.writeObject(vs[i]);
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
        long[] mt;             // the table the positions refer to
        Object[] t;
        int cap;               // its capacity
        int bucket;            // the bucket of the next mapping
        long bits;             // non-empty buckets after that, among the 64 in question: see occupied
        int nextCell;          // cell of the next mapping, ABSENT if none, IN_BIN if it is nextNode
        int current;           // cell of the mapping returned last, ABSENT if none or removed, IN_BIN if it is currentNode
        int expectedModCount;
        Node<K,V> nextNode;
        Node<K,V> currentNode;

        HashIterator() {
            expectedModCount = modCount;
            nextCell = current = ABSENT;
            if (size > 0) {
                mt = meta;
                t = cells;
                bits = occupied(mt, 0, cap = capacity());
                nextBucket();
            }
        }

        private void nextBucket() {
            long w = bits;
            int base = bucket & ~63, c = ABSENT;
            do {
                while (w == 0) {
                    if ((base += 64) >= cap) {
                        nextCell = ABSENT;
                        return;
                    }
                    w = occupied(mt, base, cap);
                }
                bucket = base + Long.numberOfTrailingZeros(w);
                w &= w - 1;
                if ((c = firstCell(mt, bucket)) == IN_BIN && (nextNode = firstNode(t, bucket)) == null)
                    c = ABSENT;
            } while (c == ABSENT);
            bits = w;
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
                int n = (int)(mt[c] >>> 32) - 2;
                if (n >= 0)
                    nextCell = n;
                else
                    nextBucket();
            }
            else if ((nextNode = (currentNode = nextNode).next) == null)
                nextBucket();
            return c;
        }

        /** The table grew without a modCount change (a compute method did it). Finds the next mapping in the new one. */
        private int relocate(int c) {
            Position<K,V> p = c >= 0 ? positionOf((int)mt[c], t[c << 1]) : positionOf(nextNode.hash, nextNode.key);
            mt = meta;
            t = cells;
            bits = occupied(mt, bucket & ~63, cap = capacity()) & (-2L << bucket);
            nextNode = p.node;
            return p.cell;
        }

        public final void remove() {
            int c = current;
            if (c == ABSENT)
                throw new IllegalStateException();
            if (modCount != expectedModCount)
                throw new ConcurrentModificationException();
            Node<K,V> e = currentNode;
            current = ABSENT;
            boolean same = (meta == mt);
            if (!same) { // the next mapping will be relocated by key on the next advance()
                Position<K,V> p = c >= 0 ? positionOf((int)mt[c], t[c << 1]) : positionOf(e.hash, e.key);
                c = p.cell;
                e = p.node;
            }
            if (c >= 0) {
                int moved = removeCell(c);
                if (same && moved >= 0 && moved == nextCell)
                    nextCell = c;
            }
            else
                removeNode(e, false);
            expectedModCount = modCount;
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
                h = (int)mt[c];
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
        long[] mt;             // the table that cell refers to
        Object[] t;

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
            int hi = getFence();
            long[] mt = m.meta;
            if (mt == null || m.capacity() < hi)
                return false;
            Object[] t = m.cells;
            if (mt != this.mt) {
                if (cell != ABSENT)
                    relocate(m);
                this.mt = mt;
                this.t = t;
            }
            while (cell != ABSENT || index < hi) {
                int c = cell;
                if (c == ABSENT) {
                    if ((cell = firstCell(mt, index++)) == IN_BIN && (node = firstNode(t, index - 1)) == null)
                        cell = ABSENT;
                }
                else {
                    if (c >= 0) {
                        if (mt[c] <= 0) { // structurally modified since the last call
                            cell = ABSENT;
                            throw new ConcurrentModificationException();
                        }
                        int h = (int)mt[c];
                        cell = nextCell(mt, c);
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

        /** The table was replaced since the last call: finds the next mapping in the new one. */
        private void relocate(HashMap<K,V> m) {
            int c = cell;
            Position<K,V> p = c >= 0 ? m.positionOf((int)mt[c], t[c << 1]) : m.positionOf(node.hash, node.key);
            cell = p.cell;
            node = p.node;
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
                if (cell != ABSENT && m.meta != mt)
                    relocate(m);
                int c = cell;
                Node<K,V> e = node;
                cell = ABSENT;
                node = null;
                if (c >= 0 && m.meta[c] <= 0) // structurally modified since the last call
                    throw new ConcurrentModificationException();
                m.traverse(what, action, b, hi, c, e);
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
                set(map.meta, map.cells, index, BIN, head, null);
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
