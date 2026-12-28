#!/bin/bash
# usage: [T=400ms] [I=4] [HEAP=8g] [JVM="-XX:+UseParallelGC"] bench/ab.sh <name> <rounds> <jmh args...>   Alternates implementations: every round runs one fork of every
# parameter combination, so slow drifts of this shared VM hit all implementations alike. Heap: 8 GB, pre-touched. T = length of one iteration, I = their number.
# Tabulate with: bench/ab.py results/<name>.r*.json
n=$1 r=$2; shift 2; cd "$(dirname "$0")/.."; j=(); for o in "-Xms${HEAP:-8g}" "-Xmx${HEAP:-8g}" -XX:+AlwaysPreTouch $JVM; do j+=(-jvmArgsAppend "$o"); done
for i in $(seq "$r"); do bench/run.sh "$n.r$i" -f 1 -wi 3 -w "${T:-400ms}" -i "${I:-4}" -r "${T:-400ms}" "${j[@]}" "$@" >> "results/$n.log" 2>&1 || { tail -5 "results/$n.log"; exit 1; }; done
