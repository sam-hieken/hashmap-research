#!/bin/bash
# usage: bench/contract.sh [part ...]    contract tests against java.util.HashMap; run bench/build.sh first
# The second JVM runs on a copy of HashMap.java with a tiny MAX_CELLS, to reach the code for huge maps.
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS; cd "$(dirname "$0")/.."
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/src/research" "$tmp/classes" target/test
javac -nowarn -d target/test -cp target/fast src/test/java/research/ContractTest.java 2>&1 | grep -v '^Note:'; [ "${PIPESTATUS[0]}" = 0 ] || exit 2
sed 's/MAX_CELLS = 1 << 29;/MAX_CELLS = 64;/' src/main/java/research/HashMap.java > "$tmp/src/research/HashMap.java"
grep -q 'MAX_CELLS = 64;' "$tmp/src/research/HashMap.java" || { echo "MAX_CELLS not patched"; exit 2; }
javac -nowarn -d "$tmp/classes" "$tmp/src/research/HashMap.java" 2>&1 | grep -v '^Note:'
run() { java -ea --add-opens java.base/java.util=ALL-UNNAMED -cp "$1" research.ContractTest "${@:2}"; }
r=0
if [ $# = 0 ]; then run "$tmp/classes:target/test" limits > "$tmp/limits.log" 2>&1 & p=$!; fi
run target/fast:target/test "$@" || r=1
if [ $# = 0 ]; then wait $p || r=1; echo "== MAX_CELLS = 64"; cat "$tmp/limits.log"; fi
exit $r
