#!/bin/bash
# usage: bench/contract.sh [part ...]    contract tests against java.util.HashMap; run bench/build.sh first
# The last JVM runs on a copy of HashMap.java with a tiny MAX_CELLS and BLOCKS, to reach the code for huge maps.
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS; cd "$(dirname "$0")/.."
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/src/research" "$tmp/classes" target/test
javac -nowarn -d target/test -cp target/fast src/test/java/research/ContractTest.java 2>&1 | grep -v '^Note:'; [ "${PIPESTATUS[0]}" = 0 ] || exit 2
sed 's/MAX_CELLS = 1 << 29;/MAX_CELLS = 64;/; s/BLOCKS = 1 << 14;/BLOCKS = 64;/' src/main/java/research/HashMap.java > "$tmp/src/research/HashMap.java"
grep -q 'MAX_CELLS = 64;' "$tmp/src/research/HashMap.java" || { echo "MAX_CELLS not patched"; exit 2; }
javac -nowarn -d "$tmp/classes" "$tmp/src/research/HashMap.java" 2>&1 | grep -v '^Note:'
run() { java $HEAP -ea --add-opens java.base/java.util=ALL-UNNAMED -cp "$1" research.ContractTest "${@:2}"; }
r=0; HEAP=   # the parts not limited to 2 GB allocate tables of the largest sizes
if [ $# != 0 ]; then run target/fast:target/test "$@"; exit $?; fi
# The parts are independent of each other: four JVMs, with about the same work each
p=(); i=0
start() { run "$@" > "$tmp/log.$i" 2>&1 & p+=($!); i=$((i + 1)); }
start target/fast:target/test constructors
HEAP=-Xmx2g
start target/fast:target/test calls exceptions nulls computeModification traversalModification
start target/fast:target/test iteratorProtocol views entries spliterators copies serialization subclasses
HEAP=
start "$tmp/classes:target/test" limits
for q in "${p[@]}"; do wait "$q" || r=1; done
cat "$tmp"/log.[0-2]; echo "== MAX_CELLS = 64"; cat "$tmp/log.3"
awk '/ scenarios, .* mismatches/ {s += $1; m += $3} END {print "TOTAL: " s " scenarios, " m " mismatches"}' "$tmp"/log.*
exit $r
