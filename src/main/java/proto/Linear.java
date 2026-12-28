package proto;
/** Design LP: open addressing, linear probing; int[] codes (0 = empty) parallel to interleaved Object[] {k,v}. Fibonacci index. Max load 3/4. */
public final class Linear implements PMap {
  static final int C = 0x5bd1e995, PHI = 0x9E3779B9;
  int[] codes = new int[16]; Object[] kv = new Object[32]; int shift = 28, size;
  static int code(Object k){ int c = k.hashCode() ^ C; return c == 0 ? 1 : c; }
  int find(Object key, int c){
    int[] cs = codes; int mask = cs.length-1, i = (c*PHI)>>>shift; Object[] t = kv;
    for(;;){ int s = cs[i & mask]; if (s==c){ Object k=t[(i&mask)<<1]; if(k==key||key.equals(k)) return i&mask; } else if (s==0) return ~(i&mask); i++; }
  }
  public Object get(Object key){ int i=find(key,code(key)); return i<0?null:kv[(i<<1)+1]; }
  public Object put(Object key,Object v){ int c=code(key), i=find(key,c);
    if(i>=0){ Object o=kv[(i<<1)+1]; kv[(i<<1)+1]=v; return o; }
    i=~i; codes[i]=c; kv[i<<1]=key; kv[(i<<1)+1]=v; if(++size>(codes.length>>2)*3) grow(); return null; }
  void grow(){ int[] oc=codes; Object[] ot=kv; int n=oc.length<<1, sh=--shift, mask=n-1; int[] nc=new int[n]; Object[] nt=new Object[n<<1];
    for(int j=0;j<oc.length;j++){ int c=oc[j]; if(c!=0){ int i=(c*PHI)>>>sh; while(nc[i]!=0) i=(i+1)&mask; nc[i]=c; nt[i<<1]=ot[j<<1]; nt[(i<<1)+1]=ot[(j<<1)+1]; } }
    codes=nc; kv=nt; }
  public Object remove(Object key){ int i=find(key,code(key)); if(i<0) return null; int[] cs=codes; Object[] t=kv; int mask=cs.length-1; Object o=t[(i<<1)+1]; int j=i;
    for(;;){ j=(j+1)&mask; int c=cs[j]; if(c==0) break; int h=(c*PHI)>>>shift; if(((j-h)&mask)>=((j-i)&mask)){ cs[i]=c; t[i<<1]=t[j<<1]; t[(i<<1)+1]=t[(j<<1)+1]; i=j; } }
    cs[i]=0; t[i<<1]=null; t[(i<<1)+1]=null; size--; return o; }
  public int size(){return size;}
  public long iterate(){ long s=0; int[] cs=codes; Object[] t=kv; for(int i=0;i<cs.length;i++) if(cs[i]!=0) s+=(t[i<<1]==t[(i<<1)+1]?1:2); return s; }
}
