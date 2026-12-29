#!/bin/bash
# Installs what this repo needs on a fresh Ubuntu 24.04 machine (as root), then builds everything once. About 3 minutes.
set -e; cd "$(dirname "$0")/.."
java -version 2>&1 | grep -q '"25' || { apt-get update -qq; apt-get install -y openjdk-25-jdk-headless; }
command -v mvn > /dev/null || apt-get install -y maven
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS
[ -f target/benchmarks.jar ] || mvn -q -DskipTests package
bench/build.sh
if [ "$1" = profiler ]; then # for bench/prof.sh: perf, and OpenJDK's disassembler plugin (the one packaged by Ubuntu does not work with JDK 25)
  apt-get install -y linux-tools-generic libcapstone-dev gcc
  t=target/tools; mkdir -p $t; ln -sf "$(ls -d /usr/lib/linux-tools-*/perf | tail -1)" $t/perf
  for f in capstone/hsdis-capstone.c hsdis.h; do curl -sSfL -o "$t/$(basename $f)" "https://raw.githubusercontent.com/openjdk/jdk/jdk-25%2B36/src/utils/hsdis/$f"; done
  i="$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")/include"
  gcc -O1 -fPIC -shared -w -DCAPSTONE_ARCH=CS_ARCH_X86 -DCAPSTONE_MODE=CS_MODE_64 -I$t -I"$i" -I"$i/linux" -I/usr/include/capstone -o $t/hsdis-amd64.so $t/hsdis-capstone.c -lcapstone
fi
# JDK 27 (Eclipse Temurin), to see what newer garbage collectors change: bench/setup-tools.sh jdk27, then e.g. JAVA=target/tools/jdk27/bin/java bench/gc.sh ...
if [ "$1" = jdk27 ] && [ ! -x target/tools/jdk27/bin/java ]; then
  mkdir -p target/tools/jdk27; f=$(mktemp)
  curl -sSfL -o "$f" "https://api.adoptium.net/v3/binary/latest/27/ga/linux/x64/jdk/hotspot/normal/eclipse"
  tar xzf "$f" -C target/tools/jdk27 --strip-components=1; rm "$f"
fi
# Renaissance (application benchmarks, 440 MB): bench/setup-tools.sh renaissance
if [ "$1" = renaissance ] && [ ! -f target/tools/renaissance/renaissance.jar ]; then
  mkdir -p target/tools/renaissance
  curl -sSfL -o target/tools/renaissance/renaissance.jar "https://github.com/renaissance-benchmarks/renaissance/releases/download/v0.16.1/renaissance-gpl-0.16.1.jar"
fi
echo ready
