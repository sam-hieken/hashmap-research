package proto;
import java.lang.invoke.*; import java.nio.ByteOrder; import java.util.Arrays;
/** Design SW: SwissTable-style; byte control array scanned 8 at a time (SWAR), triangular probing over groups, stored hashes for resize. Max load 7/8. No tombstone reclamation beyond "group has empty". */
public final class Swiss implements PMap {
  static final VarHandle L = MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);
  static final long LO=0x0101010101010101L, HI=0x8080808080808080L; static final byte EMPTY=(byte)0x80, DEL=(byte)0xFE;
  byte[] ctrl; int[] hs; Object[] kv; int gmask, size, left;
  public Swiss(){ init(16); }
  void init(int n){ ctrl=new byte[n]; Arrays.fill(ctrl,EMPTY); hs=new int[n]; kv=new Object[n<<1]; gmask=(n>>3)-1; left=n-(n>>3); }
  static int mix(Object k){ int h=k.hashCode()*0x9E3779B9; return h^(h>>>15); }
  int find(Object key,int h){ byte[] ct=ctrl; Object[] t=kv; int gm=gmask, g=(h>>>7)&gm; long pat=LO*(h&0x7f);
    for(int st=1;;st++){ long w=(long)L.get(ct,g<<3); long x=w^pat; long m=(x-LO)&~x&HI;
      while(m!=0){ int i=(g<<3)+(Long.numberOfTrailingZeros(m)>>>3); Object k=t[i<<1]; if(k==key||key.equals(k)) return i; m&=m-1; }
      if((w&~(w<<6)&HI)!=0) return -1; g=(g+st)&gm; } }
  int free(byte[] ct,int gm,int h){ int g=(h>>>7)&gm; for(int st=1;;st++){ long w=(long)L.get(ct,g<<3)&HI; if(w!=0) return (g<<3)+(Long.numberOfTrailingZeros(w)>>>3); g=(g+st)&gm; } }
  public Object get(Object key){ int i=find(key,mix(key)); return i<0?null:kv[(i<<1)+1]; }
  public Object put(Object key,Object v){ int h=mix(key), i=find(key,h); if(i>=0){ Object o=kv[(i<<1)+1]; kv[(i<<1)+1]=v; return o; }
    if(left==0) rehash(); i=free(ctrl,gmask,h); if(ctrl[i]==EMPTY) left--; ctrl[i]=(byte)(h&0x7f); hs[i]=h; kv[i<<1]=key; kv[(i<<1)+1]=v; size++; return null; }
  void rehash(){ byte[] oc=ctrl; int[] oh=hs; Object[] ot=kv; int n=oc.length; init(size> n*7/16 ? n<<1 : n);
    for(int j=0;j<n;j++) if(oc[j]>=0){ int h=oh[j], i=free(ctrl,gmask,h); ctrl[i]=oc[j]; hs[i]=h; kv[i<<1]=ot[j<<1]; kv[(i<<1)+1]=ot[(j<<1)+1]; left--; } }
  public Object remove(Object key){ int i=find(key,mix(key)); if(i<0) return null; Object o=kv[(i<<1)+1]; long w=(long)L.get(ctrl,i&~7); if((w&~(w<<6)&HI)!=0){ ctrl[i]=EMPTY; left++; } else ctrl[i]=DEL; kv[i<<1]=kv[(i<<1)+1]=null; size--; return o; }
  public int size(){return size;}
  public long iterate(){ long s=0; Object[] t=kv; byte[] c=ctrl; for(int i=0;i<c.length;i++) if(c[i]>=0) s+=(t[i<<1]==t[(i<<1)+1]?1:2); return s; }
}
