#!/bin/bash
# Fast build into target/fast. Needs one prior `mvn package`; its jar, stripped of our own (stale) classes, supplies the dependencies.
cd "$(dirname "$0")/.." && if [ ! -f target/deps.jar ]; then python3 - <<'P'
import zipfile
i=zipfile.ZipFile('target/benchmarks.jar'); o=zipfile.ZipFile('target/deps.jar','w',zipfile.ZIP_DEFLATED); seen=set()
for n in i.namelist():
    if n not in seen and not n.startswith(('proto/','research/','META-INF/BenchmarkList','META-INF/CompilerHints')): seen.add(n); o.writestr(n,i.read(n))
P
fi
rm -rf target/fast && mkdir -p target/fast && javac -nowarn -d target/fast -cp target/deps.jar -processor org.openjdk.jmh.generators.BenchmarkProcessor -processorpath "$(ls ~/.m2/repository/org/openjdk/jmh/jmh-generator-annprocess/1.37/*.jar):$(ls ~/.m2/repository/org/openjdk/jmh/jmh-core/1.37/*.jar):$(ls ~/.m2/repository/net/sf/jopt-simple/jopt-simple/*/*.jar | head -1):$(ls ~/.m2/repository/org/apache/commons/commons-math3/*/*.jar | head -1)" $(find src/main/java -name '*.java')
