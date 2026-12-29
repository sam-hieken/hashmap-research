#!/bin/sh
# Real work on the patched and the unpatched image, after jdkpatch/build.sh:
#   jdkpatch/realworld.sh compare   javac and javadoc output of real projects must be byte-identical (about 2 min)
#   jdkpatch/realworld.sh testlib   Guava testlib's suites for java.util's collections (about 1 min)
#   jdkpatch/realworld.sh diff      random operations and serialization on the four classes, outputs must be equal
#   jdkpatch/realworld.sh suites    Guava's and Commons Collections' own tests (about 12 min, 7 GB of memory)
# compare comes first: the others use its downloads and class files. Needs git, curl.
set -eu
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS
root=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
R=${JDKPATCH_WORK:-$root/target/jdkpatch/work}/realworld
L=$R/libs
P=$root/target/jdkpatch/image
U=$root/target/jdkpatch/image-unpatched
[ -x "$P/bin/java" ] || { echo "run jdkpatch/build.sh first"; exit 1; }
mkdir -p "$L" "$R/out" "$R/doc"

fetch() {
    clone() { [ -d "$R/$1" ] || git clone -q --depth 1 --branch "$2" "$3" "$R/$1"; }
    clone commons-lang rel/commons-lang-3.20.0 https://github.com/apache/commons-lang & p1=$!
    clone commons-collections rel/commons-collections-4.5.0 https://github.com/apache/commons-collections & p2=$!
    clone guava v33.5.0 https://github.com/google/guava & p3=$!
    for u in org/jspecify/jspecify/1.0.0 com/google/guava/failureaccess/1.0.3 com/google/errorprone/error_prone_annotations/2.41.0 \
        com/google/j2objc/j2objc-annotations/3.1 org/junit/platform/junit-platform-console-standalone/1.11.4 junit/junit/4.13.2 \
        org/hamcrest/hamcrest-core/1.3 org/easymock/easymock/5.6.0 org/objenesis/objenesis/3.4 org/apache/commons/commons-lang3/3.20.0 \
        commons-io/commons-io/2.20.0 com/google/truth/truth/1.4.4 org/openjdk/jmh/jmh-core/1.37 org/openjdk/jol/jol-core/0.17 \
        commons-codec/commons-codec/1.19.0 org/ow2/asm/asm/9.8 org/mockito/mockito-core/4.11.0 net/bytebuddy/byte-buddy/1.12.19 \
        net/bytebuddy/byte-buddy-agent/1.12.19 com/google/jimfs/jimfs/1.3.0 org/checkerframework/checker-qual/3.49.0; do
        v=${u##*/}; a=${u%/*}; a=${a##*/}
        # Google's mirror of Maven Central: Central itself answered 429 when this was written.
        [ -f "$L/$a-$v.jar" ] || curl -sSfL -o "$L/$a-$v.jar" "https://maven-central.storage-download.googleapis.com/maven2/$u/$a-$v.jar"
    done
    wait $p1; wait $p2; wait $p3
}
cp_() { ls "$L"/*.jar | grep -v commons-lang3 | tr '\n' :; }

compare() {
    fetch
    CP=$(cp_)
    rm -rf "$R/repo"; mkdir "$R/repo"; cp -r "$root/src" "$R/repo/"
    both() { "$1" unpatched & p1=$!; "$1" patched & p2=$!; wait $p1; wait $p2; } # the two images do not need each other
    classes() {
        n=$1 J=$U; [ $n = patched ] && J=$P
        O=$R/out/$n; rm -rf "$O"; mkdir -p "$O"
        comp() { # name classpath [javac option and value] directory
            p=$1 cp=$2; shift 2; extra=
            if [ $# -gt 1 ]; then extra="$1 $2"; shift 2; fi
            mkdir -p "$O/$p"; find "$1" -name '*.java' ! -name module-info.java ! -name package-info.java | sort > "$O/$p.files"
            st=0; "$J/bin/javac" -J-Xmx3g $extra -d "$O/$p" -cp "$cp" -g -parameters -proc:none -nowarn -XDsuppressNotes \
                -encoding utf8 @"$O/$p.files" > "$O/$p.log" 2>&1 || st=$?
            echo "$n $p exit=$st sources=$(wc -l < "$O/$p.files") classes=$(find "$O/$p" -name '*.class' | wc -l)"
        }
        comp repo "$CP" "$R/repo/src"
        comp lang "$CP" "$R/commons-lang/src/main/java"
        comp coll "$CP" --release 8 "$R/commons-collections/src/main/java"
        comp guava "$CP" "$R/guava/guava/src"
        comp testlib "$CP:$O/guava" "$R/guava/guava-testlib/src"
        comp guavatests "$CP:$O/guava:$O/testlib" --add-exports java.base/sun.security.jca=ALL-UNNAMED "$R/guava/guava-tests/test"
        comp colltests "$CP:$O/coll:$O/testlib:$O/guava:$L/commons-lang3-3.20.0.jar" --release 8 "$R/commons-collections/src/test/java"
    }
    both classes
    diff -r -q -x '*.log' -x '*.files' "$R/out/unpatched" "$R/out/patched" && echo CLASS FILES IDENTICAL
    doc() {
        n=$1 J=$U; [ $n = patched ] && J=$P
        rm -rf "$R/doc/$n"
        "$J/bin/javadoc" -J-Xmx3g -quiet -notimestamp -Xdoclint:none -private -linksource -use -d "$R/doc/$n" \
            -cp "$CP:$R/out/unpatched/guava" -encoding utf8 @"$R/out/unpatched/guava.files" > "$R/doc/$n.log" 2>&1
        echo "javadoc $n: $(find "$R/doc/$n" -type f | wc -l) files"
    }
    both doc
    diff -r -q "$R/doc/unpatched" "$R/doc/patched" && echo JAVADOC IDENTICAL
}

testlib() {
    O=$R/out/unpatched; p=com.google.common.collect.testing
    for i in $U $P; do
        echo "== $i"
        "$i/bin/java" -cp "$O/testlib:$O/guava:$(cp_)" org.junit.runner.JUnitCore $p.TestsForMapsInJavaUtil \
            $p.TestsForSetsInJavaUtil $p.TestsForListsInJavaUtil $p.TestsForQueuesInJavaUtil > "$R/testlib-${i##*/}.log" 2>&1 || true
        tail -n 3 "$R/testlib-${i##*/}.log"
    done
    f() { grep -E '^[0-9]+\) ' "$R/testlib-$1.log" | sed 's/@[0-9a-f]*//g'; }
    f image-unpatched > "$R/u.fail"; f image > "$R/p.fail"
    diff "$R/u.fail" "$R/p.fail" && echo SAME FAILURES
}

difftest() {
    D=$R/diff; mkdir -p "$D"
    "$U/bin/javac" -d "$D" "$root/jdkpatch/tests/Diff.java"
    "$U/bin/java" -cp "$D" Diff > "$D/unpatched.txt"
    "$P/bin/java" -cp "$D" Diff > "$D/patched.txt"
    cmp "$D/unpatched.txt" "$D/patched.txt" && echo TRANSCRIPTS IDENTICAL
    # and each reads the streams the other wrote
    [ "$("$P/bin/java" -cp "$D" Diff "$D/unpatched.txt" | md5sum)" = "$("$U/bin/java" -cp "$D" Diff "$D/patched.txt" | md5sum)" ] &&
        echo CROSS DESERIALIZATION IDENTICAL
    # Integer-only maps, maps that had other keys, unusual and illegal load factors
    "$U/bin/javac" -d "$D" "$root/jdkpatch/tests/SerialCheck.java"
    "$U/bin/java" -cp "$D" SerialCheck > "$D/serial-unpatched.txt"
    "$P/bin/java" -cp "$D" SerialCheck > "$D/serial-patched.txt"
    cmp "$D/serial-unpatched.txt" "$D/serial-patched.txt" && echo SERIALIZED BYTES IDENTICAL
    "$P/bin/java" -cp "$D" SerialCheck "$D/serial-unpatched.txt" > "$D/read-patched.txt"
    "$U/bin/java" -cp "$D" SerialCheck "$D/serial-patched.txt" > "$D/read-unpatched.txt"
    cmp "$D/read-unpatched.txt" "$D/read-patched.txt" && echo CROSS READING IDENTICAL
}

suites() {
    O=$R/out/unpatched   # the classes are identical; the same ones run on both
    CP=$(cp_)
    classes=$(cd "$O/guavatests" && find . -name '*Test.class' | sed 's#^\./##; s#\.class$##; s#/#.#g' | sort)
    guava() { # image
        cd "$R/guava/guava-tests" && "$1/bin/java" -Xmx2g --add-exports java.base/sun.security.jca=ALL-UNNAMED \
            -cp "$O/guavatests:$O/testlib:$O/guava:$CP" org.junit.runner.JUnitCore $classes > "$R/guava-${1##*/}.log" 2>&1 || true
    }
    coll() { # image
        cd "$R/commons-collections" && "$1/bin/java" -Xmx2g -jar "$L/junit-platform-console-standalone-1.11.4.jar" execute \
            --disable-banner --details=tree --details-theme=ascii --disable-ansi-colors \
            -cp "$O/colltests:$O/testlib:$O/guava:$O/coll:src/test/resources:$L/commons-lang3-3.20.0.jar:$CP" \
            --scan-classpath "$O/colltests" > "$R/coll-${1##*/}.log" 2>&1 || true
    }
    # three at a time, 2 GB each; the two runs of Commons Collections share a working directory, so they run one after the other
    (guava "$U") & (guava "$P") & (coll "$U"; coll "$P") &
    wait
    for i in $U $P; do
        n=${i##*/}
        echo "== guava $n: $(grep -E '^(OK |Tests run:)' "$R/guava-$n.log" | tail -n 1)"
        echo "== collections $n:"; grep -E 'tests (successful|failed)' "$R/coll-$n.log" || true
        grep -E '^[0-9]+\) ' "$R/guava-$n.log" | sed 's/^[0-9]*) //; s/@[0-9a-f]*//g' | sort > "$R/guava-$n.fail" || true
        grep -F '[X]' "$R/coll-$n.log" | sed 's/@[0-9a-f]*//g; s/[0-9.]* ms//' | sort > "$R/coll-$n.fail" || true
    done
    for t in guava coll; do
        diff "$R/$t-image-unpatched.fail" "$R/$t-image.fail" > "$R/$t.diff" && echo "$t: SAME FAILURES ($(wc -l < "$R/$t-image.fail"))" || { echo "$t: DIFFERENT FAILURES"; head -n 20 "$R/$t.diff"; }
    done
}

case "${1:-}" in
    compare|testlib|suites) "$1" ;;
    diff) difftest ;;
    *) echo "usage: $0 compare|testlib|diff|suites"; exit 2 ;;
esac
