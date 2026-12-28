package proto;
import org.openjdk.jmh.annotations.*; import java.util.*; import java.util.concurrent.TimeUnit;
/** Copy constructor; a pool of maps with at least 64k entries in total, used in turn. ns per invocation, divide by n. */
@State(Scope.Thread) @BenchmarkMode(Mode.AverageTime) @OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations=4,time=1) @Measurement(iterations=4,time=1) @Fork(1)
public class ProtoCopy {
  @Param({"JDK","NEW"}) String impl; @Param({"3","12","100","1500","100000","1500000"}) int n; @Param({"STRING"}) String keys; Map<Object,Object>[] ms; int at;
  @Setup public void setup(){ ProtoBench.pollute(impl); int c=Math.max(1,(1<<16)/n); ms=new Map[c]; List<Integer> ids=new ArrayList<>(); for(int i=0;i<c*n;i++) ids.add(i); Collections.shuffle(ids,new Random(42));
    for(int x=0;x<c;x++){ ms[x]=impl.equals("JDK")?new HashMap<>():new research.HashMap<>(); for(int i=0;i<n;i++){ Object k=ProtoBench.key(keys,ids.get(x*n+i)); ms[x].put(k,k); } } }
  @Benchmark public Object copy(){ if(++at==ms.length) at=0; return impl.equals("JDK")?new HashMap<>(ms[at]):new research.HashMap<>(ms[at]); }
}
