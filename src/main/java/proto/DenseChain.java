package proto;
import java.util.Arrays;
/** Design DC: dense entry arrays + int[] bucket heads with int next links (chaining). Every link = target's hash tag bits | (entry+1). JDK spread function, JDK load factor. */
public final class DenseChain implements PMap {
  int[] idx=new int[16], hs=new int[12], nx=new int[12]; Object[] kv=new Object[24]; int size, used, free=-1;
  static int spread(int h){ return h^(h>>>16); }
  public Object get(Object key){ int p=spread(key.hashCode()); int[] ix=idx; int mask=ix.length-1, s=ix[p&mask];
    while(s!=0){ int e=(s&mask)-1; if(((s^p)&~mask)==0){ Object[] t=kv; Object k=t[e<<1]; if(k==key||key.equals(k)) return t[(e<<1)+1]; } s=nx[e]; } return null; }
  public Object put(Object key,Object v){ int p=spread(key.hashCode()); int mask=idx.length-1, s=idx[p&mask];
    while(s!=0){ int e=(s&mask)-1; if(((s^p)&~mask)==0){ Object k=kv[e<<1]; if(k==key||key.equals(k)){ Object o=kv[(e<<1)+1]; kv[(e<<1)+1]=v; return o; } } s=nx[e]; }
    int e; if(free>=0){ e=free; free=nx[e]; } else { if(used==hs.length){ grow(); mask=idx.length-1; } e=used++; }
    hs[e]=p; kv[e<<1]=key; kv[(e<<1)+1]=v; int b=p&mask; nx[e]=idx[b]; idx[b]=(p&~mask)|(e+1); size++; return null; }
  void grow(){ int n=hs.length<<1; hs=Arrays.copyOf(hs,n); kv=Arrays.copyOf(kv,n<<1); int[] nn=new int[n], ix=new int[idx.length<<1], a=hs; int mask=ix.length-1; for(int e=0;e<used;e++){ int p=a[e], b=p&mask; nn[e]=ix[b]; ix[b]=(p&~mask)|(e+1);} idx=ix; nx=nn; }
  public Object remove(Object key){ int p=spread(key.hashCode()), mask=idx.length-1, b=p&mask, s=idx[b], pe=-1;
    while(s!=0){ int e=(s&mask)-1; if(((s^p)&~mask)==0){ Object k=kv[e<<1]; if(k==key||key.equals(k)){ Object o=kv[(e<<1)+1]; if(pe<0) idx[b]=nx[e]; else nx[pe]=nx[e]; kv[e<<1]=kv[(e<<1)+1]=null; nx[e]=free; free=e; size--; return o; } } pe=e; s=nx[e]; } return null; }
  public int size(){return size;}
  public long iterate(){ long s=0; Object[] t=kv; for(int e=0,n=used<<1;e<n;e+=2){ Object k=t[e]; if(k!=null) s+=(k==t[e+1]?1:2);} return s; }
}
