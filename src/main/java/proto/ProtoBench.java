package proto;
import org.openjdk.jmh.annotations.*; import org.openjdk.jmh.infra.Blackhole; import java.util.*; import java.util.concurrent.TimeUnit;
@State(Scope.Thread) @BenchmarkMode(Mode.AverageTime) @OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations=4,time=1) @Measurement(iterations=4,time=1) @Fork(value=1,jvmArgsAppend={"-Xms10g","-Xmx10g","-XX:+AlwaysPreTouch"})
public class ProtoBench {
  static final int Q=Integer.getInteger("q",1<<16), MQ=Q-1; // -Dq=4194304: look up most of a large map, not only 64k keys that fit into the cache
  @Param({"JDK","LP","SW","DL0","DL0M","DL1M","DC","DC2","HC"}) String impl;
  @Param({"12","1000","100000","1000000","10000000"}) int n;
  @Param({"INT_DENSE","INT_RAND","STRING"}) String keys;
  Object[] in; PMap m; Object[] hitQ, missQ; int pos;
  static PMap make(String s){ return switch(s){ case "JDK"->new Jdk(); case "LP"->new Linear(); case "SW"->new Swiss(); case "DL0"->new DenseLinear(0,false); case "DL0M"->new DenseLinear(0,true); case "DL1M"->new DenseLinear(1,true); case "DC"->new DenseChain(); case "DC2"->new DenseChain2(); case "HC"->new Home(); case "D16"->new Dense16(); case "NEW"->new New(); case "OC"->new Overflow(); case "OQ"->new Overflow(16,2); case "OW"->new OverflowWalk(16,2); case "OV"->new OverflowWalk(16,3); default->throw new Error(s);}; }
  static Object key(String t,int i){ return switch(t){ case "INT_DENSE"->Integer.valueOf(i); case "INT_RAND"->Integer.valueOf(i*0x2545F491+77); case "STRING"->"user:"+i; default->throw new Error(t);}; }
  record Rec(int a,String b){}
  /** Gives every implementation the megamorphic hashCode/equals profile HashMap has in real applications. Without this, fresh
   *  prototype code gets monomorphic inlining that java.util.HashMap (already used by the JDK itself) does not. */
  static void pollute(String impl){ // small maps of all sizes as well: implementations may have separate code for them
    for(int i=0;i<60000;i++){ PMap m=make(impl); int n=1+i%14; Object[] ks=new Object[n]; for(int j=0;j<n;j++){ int x=i*7+j*j; ks[j]=switch((i+j)%5){ case 0->"p"+x; case 1->(long)x; case 2->x; case 3->(double)x; default->new Rec(x,"x"); }; m.put(ks[j],x); }
      for(int j=0;j<n;j++) if(m.get(ks[j])==ks||m.get(i+j)==ks||m.get("q"+j)==ks) throw new Error(); if(m.iterate()==-1) throw new Error(); for(int j=0;j<n;j+=2) m.remove(ks[j]); }
    for(int r=0;r<4;r++){ PMap m=make(impl); for(int i=0;i<20000;i++){ Object[] ks={"p"+i,(long)i,i,(double)i,new Rec(i,"x")}; for(Object k:ks) m.put(k,k); }
      for(int i=0;i<20000;i++){ Object[] ks={"p"+i,(long)i,i+(i&1)*50000,(double)i,new Rec(i,"x"),"q"+i}; for(Object k:ks) if(m.get(k)==ks) throw new Error(); }
      for(int i=0;i<20000;i++){ Object[] ks={"p"+i,(long)i,i,(double)i,new Rec(i,"x")}; for(Object k:ks) m.remove(k); } } }
  @Setup public void setup(){ pollute(impl); SplittableRandom r=new SplittableRandom(42); in=new Object[n]; for(int i=0;i<n;i++) in[i]=key(keys,i);
    if(!keys.equals("INT_DENSE")) for(int i=n-1;i>0;i--){ int j=r.nextInt(i+1); Object t=in[i]; in[i]=in[j]; in[j]=t; }
    m=make(impl); for(Object k:in) m.put(k,k); hitQ=new Object[Q]; missQ=new Object[Q];
    for(int i=0;i<Q;i++){ hitQ[i]=key(keys,r.nextInt(n)); missQ[i]=key(keys,n+r.nextInt(n)); hitQ[i].hashCode(); missQ[i].hashCode(); } }
  @Benchmark public Object getHit(){ return m.get(hitQ[pos++&MQ]); }
  @Benchmark public Object getMiss(){ return m.get(missQ[pos++&MQ]); }
}
