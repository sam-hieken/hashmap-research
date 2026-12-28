package proto;
import java.util.Arrays;
/** Design DC2: DenseChain plus tail insertion (= exact java.util.HashMap iteration order) and a "has next" bit (31) in each link,
 *  so that a lookup whose tag mismatches the last entry of a chain never touches that entry. */
public final class DenseChain2 implements PMap {
  static final int MORE=1<<31;
  int[] idx=new int[16], hs=new int[12], nx=new int[12]; Object[] kv=new Object[24]; int size, used, free=-1;
  static int spread(int h){ return h^(h>>>16); }
  public Object get(Object key){ int p=spread(key.hashCode()); int[] ix=idx; int mask=ix.length-1, s=ix[p&mask];
    while(s!=0){ int e=(s&mask)-1; if(((s^p)&~mask&~MORE)==0){ Object[] t=kv; Object k=t[e<<1]; if(k==key||key.equals(k)) return t[(e<<1)+1]; } if(s>=0) break; s=nx[e]; } return null; }
  public Object put(Object key,Object v){ int p=spread(key.hashCode()); int mask=idx.length-1, b=p&mask, s=idx[b], pe=-1, le=-1;
    while(s!=0){ int e=(s&mask)-1; if(((s^p)&~mask&~MORE)==0){ Object k=kv[e<<1]; if(k==key||key.equals(k)){ Object o=kv[(e<<1)+1]; kv[(e<<1)+1]=v; return o; } } pe=le; le=e; if(s>=0) break; s=nx[e]; }
    int e; if(free>=0){ e=free; free=nx[e]; } else { if(used==hs.length){ grow(); add(used++,p,key,v); size++; return null; } e=used++; }
    hs[e]=p; kv[e<<1]=key; kv[(e<<1)+1]=v; nx[e]=0; link(idx,nx,b,pe,le,(p&~mask&~MORE)|(e+1)); size++; return null; }
  void add(int e,int p,Object key,Object v){ hs[e]=p; kv[e<<1]=key; kv[(e<<1)+1]=v; int mask=idx.length-1; append(idx,nx,mask,p,e); }
  static void append(int[] ix,int[] nn,int mask,int p,int e){ int b=p&mask, s=ix[b], pe=-1, le=-1; while(s!=0){ pe=le; le=(s&mask)-1; if(s>=0) break; s=nn[le]; } link(ix,nn,b,pe,le,(p&~mask&~MORE)|(e+1)); }
  static void link(int[] ix,int[] nn,int b,int pe,int le,int l){ if(le<0) ix[b]=l; else { nn[le]=l; if(pe<0) ix[b]|=MORE; else nn[pe]|=MORE; } }
  /** Order must follow the old chains, not entry numbers (they differ once slots were reused). */
  void grow(){ int n=hs.length<<1; hs=Arrays.copyOf(hs,n); kv=Arrays.copyOf(kv,n<<1); int[] nn=new int[n], ix=new int[idx.length<<1], a=hs, ox=idx, on=nx; int mask=ix.length-1, om=ox.length-1;
    for(int b=0;b<=om;b++) for(int s=ox[b];s!=0;){ int e=(s&om)-1; append(ix,nn,mask,a[e],e); if(s>=0) break; s=on[e]; } idx=ix; nx=nn; }
  public Object remove(Object key){ int p=spread(key.hashCode()), mask=idx.length-1, b=p&mask, s=idx[b], ppe=-1, pe=-1;
    while(s!=0){ int e=(s&mask)-1; if(((s^p)&~mask&~MORE)==0){ Object k=kv[e<<1]; if(k==key||key.equals(k)){ Object o=kv[(e<<1)+1]; int nl=nx[e];
          if(pe<0) idx[b]=nl; else { nx[pe]=nl; if(nl==0){ if(ppe<0) idx[b]&=~MORE; else nx[ppe]&=~MORE; } }
          kv[e<<1]=kv[(e<<1)+1]=null; nx[e]=free; free=e; size--; return o; } } if(s>=0) break; ppe=pe; pe=e; s=nx[e]; } return null; }
  public int size(){return size;}
  public long iterate(){ long r=0; Object[] t=kv; int[] ix=idx; int mask=ix.length-1; for(int b=0;b<=mask;b++) for(int s=ix[b];s!=0;){ int e=(s&mask)-1; r+=t[e<<1]==t[(e<<1)+1]?1:2; if(s>=0) break; s=nx[e]; } return r; }
  public void keys(java.util.List<Object> out){ int[] ix=idx; int mask=ix.length-1; for(int b=0;b<=mask;b++) for(int s=ix[b];s!=0;){ int e=(s&mask)-1; out.add(kv[e<<1]); if(s>=0) break; s=nx[e]; } }
}
