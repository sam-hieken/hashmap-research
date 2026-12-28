package proto;
import org.openjdk.jmh.annotations.*; import org.openjdk.jmh.infra.Blackhole; import java.util.*; import java.util.concurrent.TimeUnit;
@State(Scope.Thread) @BenchmarkMode(Mode.AverageTime) @OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations=4,time=1) @Measurement(iterations=4,time=1) @Fork(value=1,jvmArgsAppend={"-Xms10g","-Xmx10g","-XX:+AlwaysPreTouch"})
public class ProtoBench {
  static final int Q=1<<16, MQ=Q-1;
  @Param({"JDK","LP","SW","DL0","DL0M","DL1M","DC"}) String impl;
  @Param({"12","1000","100000","1000000","10000000"}) int n;
  @Param({"INT_DENSE","INT_RAND","STRING"}) String keys;
  Object[] in; PMap m; Object[] hitQ, missQ; int pos;
  static PMap make(String s){ return switch(s){ case "JDK"->new Jdk(); case "LP"->new Linear(); case "SW"->new Swiss(); case "DL0"->new DenseLinear(0,false); case "DL0M"->new DenseLinear(0,true); case "DL1M"->new DenseLinear(1,true); case "DC"->new DenseChain(); default->throw new Error(s);}; }
  static Object key(String t,int i){ return switch(t){ case "INT_DENSE"->Integer.valueOf(i); case "INT_RAND"->Integer.valueOf(i*0x2545F491+77); case "STRING"->"user:"+i; default->throw new Error(t);}; }
  static void warm(){ // pollute type profiles so that key.equals is not monomorphic-inlined unrealistically
    for(String im:new String[]{"JDK"}) for(int r=0;r<3;r++){ PMap m=make(im); for(int i=0;i<20000;i++){ m.put(key("STRING",i),i); m.put((long)i,i); m.put(i,i);} for(int i=0;i<20000;i++){ m.get("user:"+i); m.get((long)i); m.get(new String("x"+i)); } } }
  @Setup public void setup(){ SplittableRandom r=new SplittableRandom(42); in=new Object[n]; for(int i=0;i<n;i++) in[i]=key(keys,i);
    if(!keys.equals("INT_DENSE")) for(int i=n-1;i>0;i--){ int j=r.nextInt(i+1); Object t=in[i]; in[i]=in[j]; in[j]=t; }
    m=make(impl); for(Object k:in) m.put(k,k); hitQ=new Object[Q]; missQ=new Object[Q];
    for(int i=0;i<Q;i++){ hitQ[i]=key(keys,r.nextInt(n)); missQ[i]=key(keys,n+r.nextInt(n)); hitQ[i].hashCode(); missQ[i].hashCode(); } }
  @Benchmark public Object getHit(){ return m.get(hitQ[pos++&MQ]); }
  @Benchmark public Object getMiss(){ return m.get(missQ[pos++&MQ]); }
}
