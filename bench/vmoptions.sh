#!/bin/bash
# usage: bench/vmoptions.sh      Random tests and contract tests (fuzz.sh, contract.sh) under other collectors and JVM options. About 25 minutes on 4 CPUs, 15 of them for -Xint (interpreted code only).
cd "$(dirname "$0")/.."; r=0
while read -r o; do
  f=$(JDK_JAVA_OPTIONS="$o" bench/fuzz.sh ${o:+60} 2>&1) && a=pass || { a=FAIL; r=1; }
  c=$(JDK_JAVA_OPTIONS="$o" bench/contract.sh 2>&1) && b=pass || { b=FAIL; r=1; }
  echo "$o | random $a | contract $b, $(tail -1 <<< "$c")"
  [ $a$b = passpass ] || { grep -v "^NOTE" <<< "$f" | tail -8; grep -v "^NOTE" <<< "$c" | tail -12; }
done <<'O'
-XX:+UseZGC
-XX:+UseShenandoahGC
-XX:+UseSerialGC
-XX:+UseParallelGC
-XX:+UseCompactObjectHeaders
-XX:-UseCompressedOops
-Xcomp
-XX:TieredStopAtLevel=1
-Xint
O
exit $r
