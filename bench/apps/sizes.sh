#!/bin/bash
# usage: bench/apps/sizes.sh <Renaissance benchmark> [iterations]     Which sizes do the maps of a real program have? Runs it with an instrumented java.util.HashMap
# on the unpatched JDK. Prints how many tables of 1, 2, 4, 8, 16, ... buckets were made, by growing or at first (all), and how many as the first table of a map (first).
# Subtract the numbers of two runs with different iterations to get those of one iteration. Counting is not synchronized, so a few get lost in parallel programs.
set -e; unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS; cd "$(dirname "$0")/../.."; J=target/jdkpatch/image-unpatched/bin
d=$(mktemp -d); trap 'rm -rf "$d"' EXIT; mkdir -p "$d/src/java.base/java/util" "$d/out" "$d/main"
python3 - "$d" <<'P'
import sys
s = open('upstream/src/java.base/share/classes/java/util/HashMap.java').read()
def add(anchor, new):
    global s
    assert s.count(anchor) == 1; s = s.replace(anchor, new)
add('        threshold = newThr;\n', '        threshold = newThr;\n        int log = 31 - Integer.numberOfLeadingZeros(newCap); ALL[log]++; if (oldCap == 0) FIRST[log]++;\n')
add('    static final int DEFAULT_INITIAL_CAPACITY', '    static final long[] ALL = new long[32], FIRST = new long[32];\n    static final int DEFAULT_INITIAL_CAPACITY')
open(sys.argv[1] + '/src/java.base/java/util/HashMap.java', 'w').write(s)
open(sys.argv[1] + '/Main.java', 'w').write('''import java.util.*;
public class Main {
    public static void main(String[] a) throws Exception {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                for (String n : new String[]{"ALL", "FIRST"}) { var f = HashMap.class.getDeclaredField(n); f.setAccessible(true); System.err.println(n + " " + Arrays.toString((long[])f.get(null))); }
            } catch (ReflectiveOperationException e) { e.printStackTrace(); }
        }));
        Class.forName("org.renaissance.core.Launcher").getMethod("main", String[].class).invoke(null, (Object)a);
    }
}''')
P
$J/javac -nowarn --patch-module java.base="$d/src/java.base" -d "$d/out" "$d/src/java.base/java/util/HashMap.java" 2>&1 | grep -v '^Note' || true
$J/javac -d "$d/main" "$d/Main.java"
$J/java -Xmx3g --patch-module java.base="$d/out" --add-opens java.base/java.util=ALL-UNNAMED -cp "$d/main:target/tools/renaissance/renaissance.jar" Main -r "${2:-3}" --scratch-base "$d" "$1" 2>&1 | grep -E '^(ALL|FIRST) '
