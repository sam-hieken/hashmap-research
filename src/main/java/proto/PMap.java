package proto;
/** Minimal surface shared by the exploratory prototypes. Not contract-complete. */
public interface PMap { Object get(Object k); Object put(Object k, Object v); Object remove(Object k); int size(); long iterate(); }
