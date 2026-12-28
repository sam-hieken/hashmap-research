package proto;
/** Minimal surface shared by the exploratory prototypes. Not contract-complete. */
public interface PMap { Object get(Object k); Object put(Object k, Object v); Object remove(Object k); int size(); long iterate();
  /** Keys in iteration order; only for order-preserving designs. */ default void keys(java.util.List<Object> out){ throw new UnsupportedOperationException(); } }
