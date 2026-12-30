#!/bin/bash
# usage: bench/livekeys.sh <file> <rounds> [n] [collectors]     Does it matter what the String keys of a large live map look like? (bench.LiveKeys, results/live.md)
# Lines: collector, keys, n, order, map, ns per lookup, ns per "remove one, add one", the same without garbage collection. The order of the maps is reversed in every other round.
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS; cd "$(dirname "$0")/.."
for ((r = 0; r < $2; r++)); do for g in ${4:-G1 Parallel}; do for k in "STRING seq" "STRING rnd" "HSTRING seq" "INT seq"; do
  [ $((r % 2)) = 0 ] && o="JDK NEW" || o="NEW JDK"
  for v in $o; do x=$(java -Xms5g -Xmx5g -XX:+AlwaysPreTouch -XX:+Use${g}GC -cp target/fast:target/variants:target/deps.jar bench.LiveKeys $v ${k% *} ${3:-10000000} ${k#* }) || exit 1; echo "$g $x" >> "$1"; done
done; done; done
