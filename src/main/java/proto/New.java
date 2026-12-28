package proto;
import research.HashMap;
/** The full candidate, wrapped exactly like Jdk. */
public final class New implements PMap {
  final HashMap<Object,Object> m;
  New(){ m=new HashMap<>(); } New(int c){ m=new HashMap<>(c); }
  public Object get(Object k){return m.get(k);} public Object put(Object k,Object v){return m.put(k,v);} public Object remove(Object k){return m.remove(k);} public int size(){return m.size();}
  public long iterate(){ long s=0; for (var e: m.entrySet()) s+=System.identityHashCode(null)+(e.getKey()==e.getValue()?1:2); return s; }
}
