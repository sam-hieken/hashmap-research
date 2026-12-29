#!/bin/bash
# usage: bench/fuzz.sh [seeds per process] [steps] [first seed]      random tests against java.util.HashMap, 4 processes; run bench/build.sh first.
# --add-opens lets the fuzzer see whether java.util.HashMap has trees. Two of the processes run on a copy of HashMap.java with a tiny BLOCKS, to reach the
# code that grows big tables.
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS; cd "$(dirname "$0")/.."; r=0; p=()
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT; mkdir "$tmp/research"
sed 's/BLOCKS = 1 << 14;/BLOCKS = 64;/' src/main/java/research/HashMap.java > "$tmp/research/HashMap.java"; cp src/main/java/research/Fuzz.java "$tmp/research"
grep -q 'BLOCKS = 64;' "$tmp/research/HashMap.java" || { echo "BLOCKS not patched"; exit 2; }
javac -nowarn -d "$tmp/classes" "$tmp"/research/*.java 2>&1 | grep -v '^Note:'
for i in 0 1 2 3; do cp=target/fast; [ $i -ge 2 ] && cp=$tmp/classes
  java -Xmx512m -ea --add-opens java.base/java.util=ALL-UNNAMED -cp "$cp" research.Fuzz "${1:-150}" "${2:-2000}" $((${3:-0} + i * 1000000)) & p+=($!); done
for q in "${p[@]}"; do wait "$q" || r=1; done; exit $r
