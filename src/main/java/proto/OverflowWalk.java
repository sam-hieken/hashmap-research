package proto;
/** Overflow with a resize that follows the chains. New overflow cells are then in bucket order, and no UNORDERED flag is needed. Parameter q: overflow cells = n/4 or n/8. */
public final class OverflowWalk extends Overflow {
  OverflowWalk(int n,int shift){ super(n,shift); }
  @Override void grow(){ long[] om=meta; Object[] ot=cells; int n=mask(om)+1, nn=2*n, c=nn+first(nn), top=nn; long[] mt=new long[c+1]; Object[] t=new Object[2*c];
    for(int g=0;g<n;g+=64){ long w=0, w2=0; for(int j=Math.min(63,n-1);j>=0;j--){ long l=om[g+j]>>>32; w=(w<<1)|(-l>>>63); w2=(w2<<1)|((1-l)>>>63); }
      for(;w!=0;w&=w-1){ int b=g+Long.numberOfTrailingZeros(w); long m=om[b]; int x=b|((int)m&n); mt[x]=END|(m&HASH); t[x<<1]=ot[b<<1]; t[(x<<1)+1]=ot[(b<<1)+1]; }
      for(;w2!=0;w2&=w2-1){ int b=g+Long.numberOfTrailingZeros(w2), l=(int)(om[b]>>>32);
        do { long m=om[l], q; int x=b|((int)m&n), f=x;
          if((q=mt[x])!=0){ for(int y;(y=(int)(q>>>32))>1;) q=mt[x=y]; if((f=top)==c){ meta=mt; cells=t; mt[c]=top; moreOverflow(); mt=meta; t=cells; c=mt.length-1; } top++; mt[x]=(q&HASH)|((long)f<<32); }
          mt[f]=END|(m&HASH); t[f<<1]=ot[l<<1]; t[(f<<1)+1]=ot[(l<<1)+1]; l=(int)(m>>>32); } while(l>1); } }
    mt[c]=top; meta=mt; cells=t; }
}
