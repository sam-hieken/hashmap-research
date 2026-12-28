package proto;
import org.openjdk.jmh.annotations.*; import java.util.concurrent.TimeUnit;
/** Whole-structure operations; scores are ns per invocation, divide by n. */
@State(Scope.Thread) @BenchmarkMode(Mode.AverageTime) @OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations=4,time=1) @Measurement(iterations=4,time=1) @Fork(value=1,jvmArgsAppend={"-Xms10g","-Xmx10g","-XX:+AlwaysPreTouch"})
public class ProtoBulk {
  @Param({"JDK","LP","SW","DL0","DL0M","DL1M","DC","DC2","HC"}) String impl;
  @Param({"12","1000","100000","1000000","10000000"}) int n;
  @Param({"INT_DENSE","INT_RAND","STRING"}) String keys;
  Object[] in; PMap m; int pos;
  @Setup public void setup(){ ProtoBench b=new ProtoBench(); b.impl=impl; b.n=n; b.keys=keys; b.setup(); in=b.in; m=b.m; }
  @Benchmark public Object build(){ PMap x=ProtoBench.make(impl); for(Object k:in) x.put(k,k); return x; }
  @Benchmark public long iterate(){ return m.iterate(); }
  @Benchmark public Object churn(){ Object k=in[pos]; if(++pos==n) pos=0; Object v=m.remove(k); m.put(k,k); return v; }
}
