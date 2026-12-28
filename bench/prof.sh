#!/bin/bash
# usage: bench/prof.sh <output file> <jmh args, exactly one benchmark and parameter combination>     Shows the hottest machine code of a benchmark.
# Needs `bench/setup-tools.sh profiler`. This VM has no hardware counters, so samples are timer-based and skid by some instructions.
# Then: bench/hotlines.py <output file> sums the profile by Java source line.
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS; cd "$(dirname "$0")/.."; export LD_LIBRARY_PATH=$PWD/target/tools PATH=$PWD/target/tools:$PATH; o=$1; shift
java -cp target/fast:target/variants:target/deps.jar org.openjdk.jmh.Main "$@" -f 1 -wi 4 -w 500ms -i 6 -r 500ms -jvmArgsAppend "-Xms${HEAP:-2g}" -jvmArgsAppend "-Xmx${HEAP:-2g}" -prof "perfasm:events=cpu-clock;hotThreshold=0.01;mergeMargin=48;top=40" > "$o" 2>&1; tail -3 "$o"
