package proto;
import java.util.Arrays;
/** Design DL: dense entry arrays + int[] index with linear probing. Slot = hash tag bits | (entry+1). Backward-shift deletion, entry free list. idxShift: 0 => index = capacity (load .375-.75), 1 => twice that. */
public class DenseLinear implements PMap {
  final int extra; final int M;
  int[] idx, hs; Object[] kv; int size, used, free=-1;
  public DenseLinear(int extra,boolean mul){ this.extra=extra; M=mul?0x9E3779B9:1; idx=new int[16<<extra]; hs=new int[12]; kv=new Object[24]; }
  final int spread(int h){ h*=M; return h^(h>>>16); }
  public Object get(Object key){ int p=spread(key.hashCode()); int[] ix=idx; int mask=ix.length-1, i=p&mask, s;
    while((s=ix[i])!=0){ if(((s^p)&~mask)==0){ int e=(s&mask)-1; Object[] t=kv; Object k=t[e<<1]; if(k==key||key.equals(k)) return t[(e<<1)+1]; } i=(i+1)&mask; } return null; }
  public Object put(Object key,Object v){ int h=key.hashCode(), p=spread(h); int[] ix=idx; int mask=ix.length-1, i=p&mask, s;
    while((s=ix[i])!=0){ if(((s^p)&~mask)==0){ int e=(s&mask)-1; Object[] t=kv; Object k=t[e<<1]; if(k==key||key.equals(k)){ Object o=t[(e<<1)+1]; t[(e<<1)+1]=v; return o; } } i=(i+1)&mask; }
    int e; if(free>=0){ e=free; free=hs[e]; } else { if(used==hs.length){ grow(); ix=idx; mask=ix.length-1; i=p&mask; while(ix[i]!=0) i=(i+1)&mask; } e=used++; }
    hs[e]=h; kv[e<<1]=key; kv[(e<<1)+1]=v; ix[i]=(p&~mask)|(e+1); size++; return null; }
  void grow(){ int n=hs.length<<1; hs=Arrays.copyOf(hs,n); kv=Arrays.copyOf(kv,n<<1); int[] ix=new int[idx.length<<1]; int mask=ix.length-1; int[] a=hs; for(int e=0;e<used;e++){ int p=spread(a[e]), i=p&mask; while(ix[i]!=0) i=(i+1)&mask; ix[i]=(p&~mask)|(e+1);} idx=ix; }
  public Object remove(Object key){ int p=spread(key.hashCode()); int[] ix=idx; int mask=ix.length-1, i=p&mask, s;
    while((s=ix[i])!=0){ if(((s^p)&~mask)==0){ int e=(s&mask)-1; Object k=kv[e<<1]; if(k==key||key.equals(k)){ Object o=kv[(e<<1)+1]; int j=i;
        for(;;){ j=(j+1)&mask; int z=ix[j]; if(z==0) break; int home=spread(hs[(z&mask)-1])&mask; if(((j-home)&mask)>=((j-i)&mask)){ ix[i]=z; i=j; } }
        ix[i]=0; kv[e<<1]=null; kv[(e<<1)+1]=null; hs[e]=free; free=e; size--; return o; } } i=(i+1)&mask; } return null; }
  public int size(){return size;}
  public long iterate(){ long s=0; Object[] t=kv; for(int e=0,n=used<<1;e<n;e+=2){ Object k=t[e]; if(k!=null) s+=(k==t[e+1]?1:2);} return s; }
}
