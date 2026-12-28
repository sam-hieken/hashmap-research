#!/bin/bash
# usage: [HEAP=4g] [JVM="-XX:+UseParallelGC"] [JAVA=path/to/java] [S=3] bench/gc.sh <output file> <rounds> "<impls>" "<sizes>" "<keys>" "<modes>"      e.g. bench/gc.sh results/x.txt 2 "JDK NEW" "1500 100000" INT "new old"
# Runs bench.BuildAndCollect (see there), alternating the implementations, S seconds each (plus 3 for starting up). Prints a table:
# ns per mapping in total, and in brackets the part spent in pauses of the garbage collector; for the others also the ratio of the total to the first one.
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS; cd "$(dirname "$0")/.."; o=$1; : > "$o"
for i in $(seq "$2"); do for n in $4; do for k in $5; do for m in $6; do for v in $3; do
  "${JAVA:-java}" "-Xms${HEAP:-4g}" "-Xmx${HEAP:-4g}" -XX:+AlwaysPreTouch $JVM -cp target/fast:target/variants:target/deps.jar bench.BuildAndCollect "$v" "$n" "$k" "$m" "${S:-3}" >> "$o" || exit 1
done; done; done; done; done
bench/gc.py "$3" "$o"
