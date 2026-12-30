#!/bin/sh
# OpenJDK's tests (tag jdk-25+36) on the patched and the unpatched image, with jtreg.
#   jdkpatch/build.sh && jdkpatch/test.sh            # the group java/util, then the extra groups
#   jdkpatch/test.sh test/jdk/java/util/HashMap      # only these; directories outside the default checkout are fetched
#   NAME=zgc VM="-XX:+UseZGC" jdkpatch/test.sh test/jdk/java/util     # with JVM options; NAME names the reports, so that several runs can go side by side
#   CONC=1 ... (tests at the same time per image, default 2)
# Downloads jtreg (it brings JUnit and TestNG) and the tests into $JDKPATCH_WORK (default target/jdkpatch/work).
# Needs git, curl, unzip. About 25 minutes on 4 CPUs for java/util, 8 for the extra groups.
set -eu
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS
root=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
work=${JDKPATCH_WORK:-$root/target/jdkpatch/work}
jdk=$(dirname -- "$(dirname -- "$(readlink -f "$(command -v java)")")")
[ -x "$root/target/jdkpatch/image/bin/java" ] || { echo "run jdkpatch/build.sh first"; exit 1; }
mkdir -p "$work"
if [ ! -d "$work/jtreg" ]; then
    curl -sSfL -o "$work/jtreg.zip" 'https://builds.shipilev.net/jtreg/jtreg-8.1%2B1.zip'
    echo "8a538bc5cc5fc07dd40a36079ace096086cc27e9  $work/jtreg.zip" | sha1sum -c -
    unzip -q "$work/jtreg.zip" -d "$work"
fi
if [ ! -d "$work/jdk" ]; then
    git clone -q --depth 1 --filter=blob:none --sparse --branch jdk-25+36 https://github.com/openjdk/jdk "$work/jdk"
    git -C "$work/jdk" sparse-checkout set test/jdk/java/util test/lib test/jtreg-ext lib make/conf test/jdk/lib \
        test/jdk/java/text/testlib test/jdk/java/io/Serializable test/jdk/java/beans/XMLEncoder test/jdk/java/lang/invoke
fi
# TEST.groups names directories that the sparse checkout does not have, and jtreg rejects that.
: > "$work/jdk/test/jdk/TEST.groups"
# The adapted WhiteBoxResizeTest, inside the tree so that TEST.ROOT applies to it.
mkdir -p "$work/jdk/test/jdk/zz_jdkpatch"
cp "$root/jdkpatch/tests/WhiteBoxResizeTest.java" "$work/jdk/test/jdk/zz_jdkpatch/"

run() { # name image tests...
    name=$1 image=$2; shift 2
    (cd "$work/jdk" && JAVA_HOME=$jdk "$work/jtreg/bin/jtreg" -testjdk:"$root/target/jdkpatch/$image" -agentvm -conc:${CONC:-2} -a \
        -ignore:quiet -timeoutFactor:4 -v:summary -w:"$work/JTwork/$name" -r:"$work/JTreport/$name" \
        $(for o in ${VM:-}; do echo "-vmoption:$o"; done) \
        $(for l in "$work"/jdk/test/*/ProblemList.txt "$work"/jdk/test/hotspot/jtreg/ProblemList.txt; do [ -f "$l" ] && echo "-exclude:$l"; done) "$@") > "$work/$name.log" 2>&1 || true
}
group() { # name tests...   (both images side by side)
    g=$1; shift
    run "$g-patched" image "$@" & run "$g-unpatched" image-unpatched "$@" & wait
    for v in patched unpatched; do
        echo "== $g $v: $(grep '^Test results' "$work/$g-$v.log")"
        grep -v ' Passed\.' "$work/JTreport/$g-$v/text/summary.txt" | cut -c1-160 || true
    done
}
if [ $# -gt 0 ]; then
    for d in "$@"; do [ -e "$work/jdk/$d" ] || git -C "$work/jdk" sparse-checkout add "$d"; done
    for s in langtools hotspot/jtreg; do [ -d "$work/jdk/test/$s" ] && : > "$work/jdk/test/$s/TEST.groups"; done
    group "${NAME:-custom}" "$@"
else
    group util test/jdk/java/util
    group extra test/jdk/java/io/Serializable test/jdk/java/beans/XMLEncoder test/jdk/java/lang/invoke
    run whitebox image test/jdk/zz_jdkpatch
    echo "== adapted WhiteBoxResizeTest, patched: $(grep '^Test results' "$work/whitebox.log")"
fi
