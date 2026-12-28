#!/bin/bash
# usage: bench/variant.sh <name> <HashMap.java or git commit>      Makes another version of the map available to the benchmarks as "-p impl=JDK,NEW,<name>",
# so that versions can be compared round by round in the same run. After bench/build.sh; the result is in target/variants (delete a variant there by hand).
set -e; cd "$(dirname "$0")/.."; unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS; s=target/variants-src/$1; mkdir -p "$s" target/variants
if [ -f "$2" ]; then cat "$2"; else git show "$2:src/main/java/research/HashMap.java"; fi | sed "s/^package research;/package variants.$1;/" > "$s/HashMap.java"
cat > "$s/Variant.java" <<J
package variants.$1;
public class Variant implements bench.Maps.Factory {
    public <K, V> java.util.Map<K, V> create() { return new HashMap<>(); }
    public <K, V> java.util.Map<K, V> create(int capacity) { return new HashMap<>(capacity); }
    public <K, V> java.util.Map<K, V> copy(java.util.Map<K, V> m) { return new HashMap<>(m); }
}
J
javac -nowarn -d target/variants -cp target/fast "$s"/*.java 2>&1 | grep -v '^Note:' || true
[ -f "target/variants/variants/$1/Variant.class" ]
