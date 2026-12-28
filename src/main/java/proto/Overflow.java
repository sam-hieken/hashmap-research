package proto;
import java.util.Arrays;
/**
 * Design OC ("overflow cells"): the first entry of bucket b is always in home cell b, colliding entries are linked and live in overflow
 * cells behind the home cells in the same arrays, handed out in sequence. Knuth's/Vitter's "cellar", but no entry ever uses a foreign home
 * cell, so there is no eviction and no search for a free cell. Iteration order = java.util.HashMap's.
 *
 * Arrays hold n home cells (n a power of two), then overflow cells, fewer than n in total, so n is the highest bit of the array length.
 * meta[c] = link<<32 | hash. link: 0 = empty, 1 = last in chain, else index of the next cell. Free overflow cells are negative.
 * The last long of meta is a header: free list head << 32 | flag UNORDERED | number of the first never used cell.
 */
public class Overflow implements PMap {
  static final long END=1L<<32, HASH=0xFFFFFFFFL, FREE=1L<<63; static final int UNORDERED=1<<31;
  long[] meta; Object[] cells; int size; final int firstShift;
  Overflow(){ this(16,3); }
  Overflow(int n,int firstShift){ this.firstShift=firstShift; int c=n+first(n); meta=new long[c+1]; meta[c]=n; cells=new Object[2*c]; }
  /** Initial number of overflow cells: enough up to load 0.54 (shift 3) or 0.75 (shift 2). */
  int first(int n){ return Math.min(n-2,(n>>firstShift)+6); }
  static int spread(int h){ return h^(h>>>16); }
  static int mask(long[] mt){ return Integer.MAX_VALUE>>>Integer.numberOfLeadingZeros(mt.length); }

  public Object get(Object key){ int h=spread(key.hashCode()); long[] mt=meta; Object[] t=cells; int i=h&mask(mt); long m=mt[i];
    if((int)m==h){ Object k=t[i<<1]; if(k==key||(m!=0&&key.equals(k))) return t[(i<<1)+1]; }
    for(int l;(l=(int)(m>>>32))>1;){ m=mt[l]; if((int)m==h){ Object k=t[l<<1]; if(k==key||key.equals(k)) return t[(l<<1)+1]; } }
    return null; }

  public Object put(Object key,Object v){ int h=spread(key.hashCode()); long[] mt=meta; Object[] t=cells; int mask=mask(mt), i=h&mask; long m=mt[i];
    if(m==0){
      if(size>=threshold(mask)){ grow(); insert(key,v,h); } else { mt[i]=END|(h&HASH); t[i<<1]=key; t[(i<<1)+1]=v; }
      size++; return null; }
    for(;;){ if((int)m==h){ Object k=t[i<<1]; if(k==key||key.equals(k)){ Object o=t[(i<<1)+1]; t[(i<<1)+1]=v; return o; } } int l=(int)(m>>>32); if(l==1) break; m=mt[i=l]; }
    if(size>=threshold(mask)){ grow(); insert(key,v,h); } else append(i,m,key,v,h);
    size++; return null; }
  static int threshold(int mask){ return mask+1-((mask+1)>>2); }

  /** Appends to the chain whose last cell is i with metadata m. */
  void append(int i,long m,Object key,Object v,int h){ long[] mt=meta; int e=mt.length-1; long hd=mt[e]; int f=(int)(hd>>>32);
    if(f!=0){ mt[e]=((mt[f]&~FREE)&~HASH)|(hd&HASH)|(f<i?UNORDERED&HASH:0); }
    else { f=(int)hd&Integer.MAX_VALUE; if(f==e){ moreOverflow(); mt=meta; e=mt.length-1; } mt[e]=hd+1; }
    Object[] t=cells; mt[f]=END|(h&HASH); t[f<<1]=key; t[(f<<1)+1]=v; mt[i]=(m&HASH)|((long)f<<32); }

  void moreOverflow(){ long[] om=meta; int n=mask(om)+1, e=om.length-1, c=n+Math.min(n-2,Math.max((n>>2)+6,(e-n)*2)); if(c==e) throw new Error("full");
    long[] mt=Arrays.copyOf(om,c+1); mt[c]=om[e]; mt[e]=0; meta=mt; cells=Arrays.copyOf(cells,2*c); }

  /** Insert a key known to be absent. */
  void insert(Object key,Object v,int h){ long[] mt=meta; int i=h&mask(mt); long m=mt[i];
    if(m==0){ mt[i]=END|(h&HASH); Object[] t=cells; t[i<<1]=key; t[(i<<1)+1]=v; return; }
    for(int l;(l=(int)(m>>>32))!=1;) m=mt[i=l];
    append(i,m,key,v,h); }

  void grow(){ long[] om=meta; Object[] ot=cells; int n=mask(om)+1, nn=2*n, c=nn+first(nn); long[] mt=new long[c+1]; Object[] t=new Object[2*c];
    // Home cells: the first entry of bucket b stays the first of bucket b or b+n. Collect the occupied cells of a group in a bit mask,
    // because "is this cell occupied" is a coin toss for the branch predictor.
    for(int g=0;g<n;g+=64){ long w=0; for(int j=Math.min(63,n-1);j>=0;j--) w=(w<<1)|(-(om[g+j]>>>32)>>>63);
      for(;w!=0;w&=w-1){ int b=g+Long.numberOfTrailingZeros(w); long m=om[b]; int x=b|((int)m&n); mt[x]=END|(m&HASH); t[x<<1]=ot[b<<1]; t[(x<<1)+1]=ot[(b<<1)+1]; } }
    long hd=om[om.length-1]; mt[c]=nn; meta=mt; cells=t;
    if((int)hd>=0) for(int i=n,top=(int)hd;i<top;i++){ long m=om[i]; if(m>0) insert(ot[i<<1],ot[(i<<1)+1],(int)m); }
    else for(int b=0;b<n;b++) for(int l=(int)(om[b]>>>32);l>1;l=(int)(om[l]>>>32)) insert(ot[l<<1],ot[(l<<1)+1],(int)om[l]); }

  public Object remove(Object key){ int h=spread(key.hashCode()); long[] mt=meta; Object[] t=cells; int i=h&mask(mt), p=-1; long m=mt[i]; if(m==0) return null;
    for(;;){ int l=(int)(m>>>32); if((int)m==h){ Object k=t[i<<1]; if(k==key||key.equals(k)){ Object o=t[(i<<1)+1];
          if(p>=0) mt[p]=(mt[p]&HASH)|(m&~HASH); else if(l>1){ mt[i]=mt[l]; t[i<<1]=t[l<<1]; t[(i<<1)+1]=t[(l<<1)+1]; i=l; } else mt[i]=0;
          t[i<<1]=t[(i<<1)+1]=null; if(p>=0||l>1){ int e=mt.length-1; long hd=mt[e]; mt[i]=FREE|(hd&~HASH); mt[e]=((long)i<<32)|(hd&HASH); }
          size--; return o; } } if(l==1) return null; p=i; m=mt[i=l]; } }
  public int size(){ return size; }
  public long iterate(){ long r=0; long[] mt=meta; Object[] t=cells; int mask=mask(mt); for(int b=0;b<=mask;b++){ long m=mt[b]; if(m==0) continue; int i=b; for(;;){ r+=t[i<<1]==t[(i<<1)+1]?1:2; int l=(int)(m>>>32); if(l==1) break; m=mt[i=l]; } } return r; }
  public void keys(java.util.List<Object> out){ long[] mt=meta; int mask=mask(mt); for(int b=0;b<=mask;b++){ long m=mt[b]; if(m==0) continue; int i=b; for(;;){ out.add(cells[i<<1]); int l=(int)(m>>>32); if(l==1) break; m=mt[i=l]; } } }
}
