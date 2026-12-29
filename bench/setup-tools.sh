#!/bin/bash
# usage: bench/setup-tools.sh [profiler] [jdk27] [renaissance]
# Installs what this repo needs on a fresh Ubuntu 24.04 machine (as root), then builds everything once. About 1 minute; the add-ons are downloaded in parallel.
#   profiler      for bench/prof.sh: perf, and OpenJDK's disassembler plugin (the one packaged by Ubuntu does not work with JDK 25)
#   jdk27         JDK 27 (Eclipse Temurin), to see what newer garbage collectors change; then e.g. JAVA=target/tools/jdk27/bin/java bench/gc.sh ...
#   renaissance   application benchmarks (440 MB)
set -e; cd "$(dirname "$0")/.."
java -version 2>&1 | grep -q '"25' || { apt-get update -qq; apt-get install -y openjdk-25-jdk-headless; }
command -v mvn > /dev/null || apt-get install -y maven
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS
[ -f target/benchmarks.jar ] || mvn -q -DskipTests package
bench/build.sh
t=target/tools; mkdir -p $t
profiler() {
  [ -x $t/hsdis-amd64.so ] && [ -x $t/perf ] && return
  apt-get install -y linux-tools-generic libcapstone-dev gcc
  ln -sf "$(ls -d /usr/lib/linux-tools-*/perf | tail -1)" $t/perf
  for f in capstone/hsdis-capstone.c hsdis.h; do curl -sSfL -o "$t/$(basename $f)" "https://raw.githubusercontent.com/openjdk/jdk/jdk-25%2B36/src/utils/hsdis/$f"; done
  i="$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")/include"
  gcc -O1 -fPIC -shared -w -DCAPSTONE_ARCH=CS_ARCH_X86 -DCAPSTONE_MODE=CS_MODE_64 -I$t -I"$i" -I"$i/linux" -I/usr/include/capstone -o $t/hsdis-amd64.so $t/hsdis-capstone.c -lcapstone
}
jdk27() {
  [ -x $t/jdk27/bin/java ] && return
  rm -rf $t/jdk27; mkdir -p $t/jdk27; f=$(mktemp)
  curl -sSfL -o "$f" "https://api.adoptium.net/v3/binary/latest/27/ga/linux/x64/jdk/hotspot/normal/eclipse"
  tar xzf "$f" -C $t/jdk27 --strip-components=1; rm "$f"
}
renaissance() {
  [ -f $t/renaissance/renaissance.jar ] && return
  mkdir -p $t/renaissance   # renamed at the end, so that an interrupted download is not taken for a complete one
  curl -sSfL -o $t/renaissance/part "https://github.com/renaissance-benchmarks/renaissance/releases/download/v0.16.1/renaissance-gpl-0.16.1.jar"
  mv $t/renaissance/part $t/renaissance/renaissance.jar
}
pids=
for a in "$@"; do case $a in
  profiler|jdk27|renaissance) (set -e; $a) > $t/$a.log 2>&1 & pids="$pids $!:$a";;
  *) echo "unknown add-on $a"; exit 2;;
esac; done
bad=0; for p in $pids; do wait ${p%%:*} && echo "${p#*:} ok" || { bad=1; echo "FAILED: ${p#*:}, see $t/${p#*:}.log"; }; done
[ $bad = 0 ] && echo ready
