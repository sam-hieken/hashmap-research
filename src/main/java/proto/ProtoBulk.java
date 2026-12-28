package proto;
import org.openjdk.jmh.annotations.*; import java.util.*; import java.util.concurrent.TimeUnit;
/** Iteration (ns per entry) and remove + re-insert of a random key (ns per pair). A pool of maps with at least 64k entries in total, used in turn,
 *  so that the branch predictor cannot memorise one small map. Builds: see ProtoBuild. */
@State(Scope.Thread) @BenchmarkMode(Mode.AverageTime) @OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations=4,time=1) @Measurement(iterations=4,time=1) @Fork(1)
public class ProtoBulk {
  static final int Q=1<<16;
  @Param({"JDK","HC","OQ"}) String impl; @Param({"12","1500","100000","1500000"}) int n; @Param({"INT_RAND"}) String keys;
  Object[] in; PMap[] ms; int[] pick; int at, pos;
  @Setup public void setup(){ ProtoBench.pollute(impl); int c=Math.max(1,Q/n), p=c*n; SplittableRandom r=new SplittableRandom(42); in=new Object[p]; for(int i=0;i<p;i++) in[i]=ProtoBench.key(keys,i);
    for(int i=p-1;i>0;i--){ int j=r.nextInt(i+1); Object t=in[i]; in[i]=in[j]; in[j]=t; }
    ms=new PMap[c]; for(int x=0;x<c;x++){ ms[x]=ProtoBench.make(impl); for(int i=0;i<n;i++) ms[x].put(in[x*n+i],in[x*n+i]); } pick=new int[Q]; for(int i=0;i<Q;i++) pick[i]=r.nextInt(p); }
  @Benchmark public long iterate(){ if(++at==ms.length) at=0; return ms[at].iterate(); }
  @Benchmark public Object churn(){ int i=pick[pos++&(Q-1)]; Object k=in[i]; PMap m=ms[i/n]; Object v=m.remove(k); m.put(k,k); return v; }
}
