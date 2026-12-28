package proto;
import org.openjdk.jmh.annotations.*; import java.util.*; import java.util.concurrent.TimeUnit;
/** Splits the cost of building a map: growing from empty, or into a table that is already large enough. ns per invocation, divide by n. */
@State(Scope.Thread) @BenchmarkMode(Mode.AverageTime) @OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations=4,time=1) @Measurement(iterations=4,time=1) @Fork(1)
public class ProtoBuild {
  @Param({"JDK","HC","OC","OQ"}) String impl; @Param({"1500"}) int n; @Param({"INT_RAND"}) String keys; Object[] in; int at;
  /** Every build uses other keys, else the branch predictor memorises the whole build (it did, up to at least 1500 entries). POOL keys stay in the L2 cache. */
  static final int POOL=1<<16;
  @Setup public void setup(){ ProtoBench.pollute(impl); int p=Math.max(POOL,n); SplittableRandom r=new SplittableRandom(42); in=new Object[p+n]; for(int i=0;i<p;i++) in[i]=ProtoBench.key(keys,i);
    if(!keys.equals("INT_DENSE")) for(int i=p-1;i>0;i--){ int j=r.nextInt(i+1); Object t=in[i]; in[i]=in[j]; in[j]=t; } System.arraycopy(in,0,in,p,n); }
  int next(){ int a=at, b=a+n; at= b>=in.length-n ? b-(in.length-n) : b; return a; }
  static PMap sized(String s,int n){ int c=16; while(n>c-(c>>2)) c*=2; return switch(s){ case "JDK"->new Jdk(c); case "HC"->new Home(c); case "NEW"->new New(c); case "OC"->new Overflow(c,3); case "OQ"->new Overflow(c,2); case "OW"->new OverflowWalk(c,2); default->throw new Error(s); }; }
  @Benchmark public Object grow(){ PMap x=ProtoBench.make(impl); Object[] in=this.in; for(int i=next(),e=i+n;i<e;i++) x.put(in[i],in[i]); return x; }
  Object[] live; int slot;
  /** Like grow, but the last maps with together about 3M entries stay reachable, as caches and indexes do: the garbage collector has to deal with them. */
  @Benchmark public Object growKeep(){ if(live==null) live=new Object[Math.min(4096,Math.max(1,3_000_000/n))]; if(++slot>=live.length) slot=0; return live[slot]=grow(); }
  @Benchmark public Object presized(){ PMap x=sized(impl,n); Object[] in=this.in; for(int i=next(),e=i+n;i<e;i++) x.put(in[i],in[i]); return x; }
  @Benchmark public Object alloc(){ return sized(impl,n); }
}
