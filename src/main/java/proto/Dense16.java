package proto;
/** Small-map mode "D16" (default maps, 16 buckets, up to 13 entries): entries are packed in cells 0..size-1 in insertion order; the bucket index is one
 *  long, 4 bits per bucket: 0 = empty, else 1 + first cell. meta[c] = next cell + 1 (or 0) << 32 | hash. The last long of meta is the index.
 *  Growing is Arrays.copyOf, removal moves the last entry into the hole. From the 13th entry on: OverflowWalk with 32 buckets. */
public final class Dense16 implements PMap {
  static final long HASH=0xFFFFFFFFL;
  long[] meta; Object[] cells; int size; OverflowWalk big;
  static int spread(int h){ return h^(h>>>16); }
  public Object get(Object key){ long[] mt=meta; if(mt==null) return null; int n=mt.length; if(n>16) return big.get(key); int h=spread(key.hashCode()); Object[] t=cells;
    for(int c=(int)(mt[n-1]>>>(h<<2))&15;c!=0;){ long m=mt[c-1]; if((int)m==h){ Object k=t[c-1<<1]; if(k==key||key.equals(k)) return t[(c-1<<1)+1]; } c=(int)(m>>>32); }
    return null; }
  public Object put(Object key,Object v){ long[] mt=meta; if(mt==null){ mt=meta=new long[5]; cells=new Object[8]; } int n=mt.length; if(n>16){ Object o=big.put(key,v); size=big.size; return o; }
    int h=spread(key.hashCode()), p=-1, c; Object[] t=cells; long x=mt[n-1];
    for(c=(int)(x>>>(h<<2))&15;c!=0;){ long m=mt[p=c-1]; if((int)m==h){ Object k=t[p<<1]; if(k==key||key.equals(k)){ Object o=t[(p<<1)+1]; t[(p<<1)+1]=v; return o; } } c=(int)(m>>>32); }
    int s=size; if(s==12){ toBig(); big.put(key,v); size=13; return null; }
    if(s==n-1){ long[] mt2=new long[14]; System.arraycopy(mt,0,mt2,0,4); mt2[13]=x; Object[] t2=new Object[26]; System.arraycopy(t,0,t2,0,8); meta=mt=mt2; cells=t=t2; n=14; }
    mt[s]=h&HASH; t[s<<1]=key; t[(s<<1)+1]=v; if(p<0) mt[n-1]=x|((s+1L)<<(h<<2)); else mt[p]|=(s+1L)<<32; size=s+1; return null; }
  void toBig(){ big=new OverflowWalk(32,2); long x=meta[meta.length-1]; for(int b=0;b<16;b++) for(int c=(int)(x>>>(b<<2))&15;c!=0;c=(int)(meta[c-1]>>>32)) big.insert(cells[c-1<<1],cells[(c-1<<1)+1],(int)meta[c-1]); big.size=size; meta=new long[17]; cells=null; }
  public Object remove(Object key){ long[] mt=meta; if(mt==null) return null; int n=mt.length; if(n>16){ Object o=big.remove(key); size=big.size; return o; }
    int h=spread(key.hashCode()), p=-1; Object[] t=cells;
    for(int c=(int)(mt[n-1]>>>(h<<2))&15;c!=0;){ int i=c-1; long m=mt[i]; if((int)m==h){ Object k=t[i<<1]; if(k==key||key.equals(k)){ Object o=t[(i<<1)+1]; long l=m>>>32;
        if(p<0) mt[n-1]^=(c^l)<<(h<<2); else mt[p]^=(c^l)<<32;
        int e=--size; if(e!=i){ long q=mt[e]; int g=(int)q, d=(int)(mt[n-1]>>>(g<<2))&15; if(d==e+1) mt[n-1]^=(long)(d^c)<<(g<<2); else { while((int)(mt[d-1]>>>32)!=e+1) d=(int)(mt[d-1]>>>32); mt[d-1]^=(long)(e+1^c)<<32; } mt[i]=q; t[i<<1]=t[e<<1]; t[(i<<1)+1]=t[(e<<1)+1]; }
        mt[e]=0; t[e<<1]=t[(e<<1)+1]=null; return o; } } p=i; c=(int)(m>>>32); } return null; }
  public int size(){ return size; }
  public long iterate(){ long[] mt=meta; if(mt==null) return 0; int n=mt.length; if(n>16) return big.iterate(); long r=0, x=mt[n-1]; Object[] t=cells; for(;x!=0;x>>>=4) for(int c=(int)x&15;c!=0;c=(int)(mt[c-1]>>>32)) r+=t[c-1<<1]==t[(c-1<<1)+1]?1:2; return r; }
  public void keys(java.util.List<Object> out){ long[] mt=meta; if(mt==null) return; int n=mt.length; if(n>16){ big.keys(out); return; } for(long x=mt[n-1];x!=0;x>>>=4) for(int c=(int)x&15;c!=0;c=(int)(mt[c-1]>>>32)) out.add(cells[c-1<<1]); }
}
