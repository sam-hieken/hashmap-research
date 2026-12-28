#!/bin/bash
# usage: bench/fuzz.sh [seeds per process] [steps] [first seed]    4 processes in parallel
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS; cd "$(dirname "$0")/.."; r=0; p=()
for i in 0 1 2 3; do java -ea --add-opens java.base/java.util=ALL-UNNAMED -cp target/fast research.Fuzz "${1:-150}" "${2:-2000}" $(( ${3:-0} + i * 100000 )) & p+=($!); done
for q in "${p[@]}"; do wait "$q" || r=1; done; exit $r
