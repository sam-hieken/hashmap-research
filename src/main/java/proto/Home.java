package proto;
/** Design HC ("home cell"): coalesced chaining with the main-position invariant (Lua tables, emhash).
 *  The first entry of bucket b is always stored in cell b, so the metadata and the key/value of the common case are loaded in
 *  parallel (their addresses depend only on the hash). Colliding entries live in some free cell and are linked.
 *  An entry sitting in a cell that is not its home is moved out when the cell's own bucket gets its first entry.
 *  meta[c] = link<<32 | hash; link: 0 = empty cell, <0 = last in chain, else next cell + 1. Iteration order = java.util.HashMap's. */
public final class Home implements PMap {
  static final long END=1L<<63, HM=0xFFFFFFFFL;
  long[] meta; Object[] kv; int size, rover;
  Home(){ this(16); } Home(int c){ meta=new long[c]; kv=new Object[2*c]; }
  static int spread(int h){ return h^(h>>>16); }
  public Object get(Object key){ int h=spread(key.hashCode()); long[] mt=meta; int mask=mt.length-1, i=h&mask; long m=mt[i];
    if((((int)m^h)&mask)!=0) return null; // foreign occupant
    for(;;){ if((int)m==h){ Object[] t=kv; Object k=t[i<<1]; if(k==key||(m!=0&&key.equals(k))) return t[(i<<1)+1]; }
      int l=(int)(m>>32); if(l<=0) return null; m=mt[i=l-1]; } }
  public Object put(Object key,Object v){ int h=spread(key.hashCode()); long[] mt=meta; Object[] t=kv; int mask=mt.length-1, i=h&mask, b=i; long m=mt[i];
    if(m!=0&&(((int)m^h)&mask)==0){
      for(;;){ if((int)m==h){ Object k=t[i<<1]; if(k==key||key.equals(k)){ Object o=t[(i<<1)+1]; t[(i<<1)+1]=v; return o; } } int l=(int)(m>>32); if(l<=0) break; m=mt[i=l-1]; }
      if(size+1>mt.length-(mt.length>>2)){ grow(); insert(key,v,h); } else { int f=freeCell(mt,b); set(mt,t,f,h,key,v,END); mt[i]=(m&HM)|((f+1L)<<32); } }
    else if(size+1>mt.length-(mt.length>>2)){ grow(); insert(key,v,h); }
    else { if(m!=0) evict(mt,t,b,m); set(mt,t,b,h,key,v,END); }
    size++; return null; }
  static void set(long[] mt,Object[] t,int c,int h,Object k,Object v,long link){ mt[c]=link|(h&HM); t[c<<1]=k; t[(c<<1)+1]=v; }
  /** Insert a key known to be absent. */
  void insert(Object key,Object v,int h){ long[] mt=meta; Object[] t=kv; int mask=mt.length-1, b=h&mask; long m=mt[b];
    if(m!=0){ if((((int)m^h)&mask)==0){ append(mt,t,b,m,h,key,v); return; } evict(mt,t,b,m); } set(mt,t,b,h,key,v,END); }
  void append(long[] mt,Object[] t,int b,long m,int h,Object k,Object v){ int i=b; for(int l;(l=(int)(m>>32))>0;) m=mt[i=l-1]; int f=freeCell(mt,b); set(mt,t,f,h,k,v,END); mt[i]=(m&HM)|((f+1L)<<32); }
  void evict(long[] mt,Object[] t,int b,long m){ int j=(int)m&(mt.length-1); long q; for(int l;(l=(int)((q=mt[j])>>32))!=b+1;) j=l-1; int f=freeCell(mt,b); mt[f]=m; t[f<<1]=t[b<<1]; t[(f<<1)+1]=t[(b<<1)+1]; mt[j]=(q&HM)|((f+1L)<<32); }
  int freeCell(long[] mt,int b){ for(int d=1;d<8;d++) if(mt[b^d]==0) return b^d; int r=rover, mask=mt.length-1; do r=(r+1)&mask; while(mt[r]!=0); return rover=r; }
  void grow(){ long[] om=meta; Object[] ot=kv; int n=om.length, mask=2*n-1, on=n-1; long[] mt=meta=new long[2*n]; Object[] t=kv=new Object[4*n]; int[] defer=new int[n>>2]; int d=0;
    for(int b=0;b<n;b++){ long m=om[b]; if(m==0||((int)m&on)!=b) continue; int i=b;
      for(;;){ int c=(int)m&mask; if(mt[c]==0){ mt[c]=END|(m&HM); t[c<<1]=ot[i<<1]; t[(c<<1)+1]=ot[(i<<1)+1]; } else { if(d==defer.length) defer=java.util.Arrays.copyOf(defer,d*2); defer[d++]=i; } int l=(int)(m>>32); if(l<=0) break; m=om[i=l-1]; } }
    for(int x=0;x<d;x++){ int i=defer[x], h=(int)om[i], b=h&mask; append(mt,t,b,mt[b],h,ot[i<<1],ot[(i<<1)+1]); } }
  public Object remove(Object key){ int h=spread(key.hashCode()); long[] mt=meta; Object[] t=kv; int mask=mt.length-1, i=h&mask, p=-1; long m=mt[i]; if(m==0||(((int)m^h)&mask)!=0) return null;
    for(;;){ int l=(int)(m>>32); if((int)m==h){ Object k=t[i<<1]; if(k==key||key.equals(k)){ Object o=t[(i<<1)+1];
          if(p>=0) mt[p]=(mt[p]&HM)|(m&~HM); else if(l>0){ int c=l-1; mt[i]=mt[c]; t[i<<1]=t[c<<1]; t[(i<<1)+1]=t[(c<<1)+1]; i=c; }
          mt[i]=0; t[i<<1]=t[(i<<1)+1]=null; size--; return o; } } if(l<=0) return null; p=i; m=mt[i=l-1]; } }
  public int size(){return size;}
  public long iterate(){ long r=0; long[] mt=meta; Object[] t=kv; int mask=mt.length-1; for(int b=0;b<=mask;b++){ long m=mt[b]; if(m==0||((int)m&mask)!=b) continue; int i=b; for(;;){ r+=t[i<<1]==t[(i<<1)+1]?1:2; int l=(int)(m>>32); if(l<=0) break; m=mt[i=l-1]; } } return r; }
  public void keys(java.util.List<Object> out){ long[] mt=meta; int mask=mt.length-1; for(int b=0;b<=mask;b++){ long m=mt[b]; if(m==0||((int)m&mask)!=b) continue; int i=b; for(;;){ out.add(kv[i<<1]); int l=(int)(m>>32); if(l<=0) break; m=mt[i=l-1]; } } }
}
