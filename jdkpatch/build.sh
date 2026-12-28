#!/bin/sh
# Builds target/jdkpatch/classes: the two java.base classes to put in front of the JDK's own.
# Needs JDK 25 and python3.
set -eu
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS
root=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
out=$root/target/jdkpatch
rm -rf "$out/src" "$out/classes" "$out/check" "$out/jmods" "$out/image" "$out/image-unpatched"
python3 "$root/jdkpatch/generate.py"
# Like the JDK build, compile string concatenation inline: these classes run before invokedynamic works.
javac --patch-module java.base="$out/src/java.base" -d "$out/classes" \
    -g -XDignore.symbol.file -XDstringConcat=inline -nowarn \
    "$out/src/java.base/java/util/HashMap.java" "$out/src/java.base/java/util/LinkedHashMap.java"
javac -d "$out/check" "$root/jdkpatch/Check.java"
java --patch-module java.base="$out/classes" -cp "$out/check" Check
# Two complete JDKs, built the same way, one with these classes and one without: for tools and tests that
# cannot be given options, and to compare the two. Each gets its own class data sharing archive.
jdk=$(dirname -- "$(dirname -- "$(readlink -f "$(command -v java)")")")
image= baseline=
if [ -f "$jdk/jmods/java.base.jmod" ]; then
    mkdir -p "$out/jmods"
    cp "$jdk"/jmods/*.jmod "$out/jmods/"
    "$jdk/bin/jlink" --module-path "$out/jmods" --add-modules ALL-MODULE-PATH --output "$out/image-unpatched"
    python3 "$root/jdkpatch/image.py" "$jdk/jmods/java.base.jmod" "$out/classes" "$out/jmods/java.base.jmod"
    "$jdk/bin/jlink" --module-path "$out/jmods" --add-modules ALL-MODULE-PATH --output "$out/image"
    rm -rf "$out/jmods"
    image=$out/image baseline=$out/image-unpatched
    for i in "$image" "$baseline"; do
        "$i/bin/java" -Xshare:dump -Xlog:disable -Xlog:all=off >/dev/null
        "$i/bin/java" -Xshare:on -version 2>/dev/null
    done
    "$image/bin/java" -Xshare:on -cp "$out/check" Check
else
    echo "no jmods in $jdk (install openjdk-25-jmods): not building the JDK images"
fi
cat <<EOF

Run any program on the patched JVM with
    java --patch-module java.base=$out/classes ...
(the JVM disables its class data sharing archive of java.base by itself; -Xshare:off says so explicitly),
or for a tool that starts the JVM itself:
    JDK_JAVA_OPTIONS=--patch-module=java.base=$out/classes
A JDK with the classes built in:   ${image:-not built}${image:+/bin/java}
The same build without them:       ${baseline:-not built}${baseline:+/bin/java}
EOF
