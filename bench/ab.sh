#!/bin/bash
# usage: bench/ab.sh <name> <rounds> <jmh args...>   Alternates implementations: every round runs one fork of every parameter combination,
# so slow drifts of this shared VM hit all implementations alike. Tabulate with: bench/ab.py results/<name>.r*.json
n=$1 r=$2; shift 2; cd "$(dirname "$0")/.."
for i in $(seq "$r"); do bench/run.sh "$n.r$i" -f 1 -wi 3 -w 400ms -i 4 -r 400ms "$@" >> "results/$n.log" 2>&1 || exit 1; done
