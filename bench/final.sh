#!/bin/bash
# usage: bench/final.sh <part> <first round> <last round>       The final benchmarks, results in results/final/. Every round alternates the implementations.
# Rounds that are there already are skipped, so it can be interrupted and called again. Nothing else may run on the machine meanwhile.
# parts and minutes per round:   lookups 7   big 3   bulk 6   builds 6   workloads 1   records 1   collectors 8   gcbuilds 9   alloc 3
# (big has no benchmarks that modify the map: whether a collection happens decides their result, and only java.util.HashMap allocates enough for one. See bench/live.py)
set -e; cd "$(dirname "$0")/.."; mkdir -p results/final; part=$1
jmh() { # name, then jmh arguments
  local f=final/$1; shift; [ -f "results/$f.r$round.json" ] && return
  bench/ab.sh "$f.tmp" 1 "$@"
  python3 - "results/$f.tmp.r1.json" "results/$f.r$round.json" <<'P'
import json,sys   # keeps only what ab.py needs, and what tells how it was run
o=[{'benchmark':r['benchmark'],'params':r.get('params'),'jvmArgs':[a for a in r['jvmArgs'] if a.startswith('-X')],'vmVersion':r['vmVersion'],
    'primaryMetric':{'rawData':[[float(f'{x:.4g}') for x in f] for f in r['primaryMetric']['rawData']]},
    'alloc':(r.get('secondaryMetrics') or {}).get('gc.alloc.rate.norm',{}).get('score')} for r in json.load(open(sys.argv[1]))]
open(sys.argv[2],'w').write('[\n'+',\n'.join(json.dumps(x) for x in o)+'\n]\n')
P
  rm -f "results/$f.tmp.r1.json" "results/$f.tmp.log"
}
gc() { # name, sizes, keys, modes
  local f=results/final/$1.r$round.txt; [ -f "$f" ] && return; bench/gc.sh "$f.tmp" 1 "JDK NEW" "$2" "$3" "$4" > /dev/null; mv "$f.tmp" "$f"
}
SMALL=1,4,12,24,100,1500,20000,100000,1000000
OPS="MapBench.(getHit|getHitDependent|getMiss|mergeExisting|removeAndPut)$"
for round in $(seq "$2" "$3"); do case $part in
  lookups) HEAP=2500m T=100ms I=10 jmh lookups "$OPS" -p impl=JDK,NEW -p keys=INT,STRING -p n=$SMALL;;
  big) HEAP=7g T=250ms I=8 jmh big "MapBench.(getHit|getHitDependent|getMiss)$" -p impl=JDK,NEW -p keys=INT,STRING -p n=10000000;;
  bulk) HEAP=3g T=100ms I=10 jmh bulk "BulkBench.(copy|iterateEntries|iterateKeys|forEach)$" -p impl=JDK,NEW -p keys=INT,STRING -p n=$SMALL;;
  builds) S=3 HEAP=4g gc builds "1 4 12 24 100 1500 20000 50000 100000 200000 400000 1000000" "INT STRING" "new"; S=3 HEAP=4g gc builds-old "12 1500 100000 1000000" "INT STRING" "old";;
  workloads) HEAP=3g T=1s I=5 jmh workloads "WorkloadBench" -p impl=JDK,NEW;;
  records) HEAP=2500m T=100ms I=10 jmh records "RecordBench" -p impl=JDK,NEW;;
  collectors) for g in UseParallelGC UseSerialGC UseZGC UseCompactObjectHeaders; do
      HEAP=2500m T=100ms I=8 JVM="-XX:+$g" jmh "lookups-$g" "MapBench.(getHit|getHitDependent|getMiss|removeAndPut)$" -p impl=JDK,NEW -p keys=INT,STRING -p n=12,1500,1000000; done;;
  gcbuilds) for g in UseParallelGC UseSerialGC UseZGC UseCompactObjectHeaders; do S=2 HEAP=4g JVM="-XX:+$g" gc "builds-$g" "12 1500 100000 1000000" "INT STRING" "new"; done
      S=2 HEAP=4g JAVA=target/tools/jdk27/bin/java gc builds-jdk27 "12 1500 50000 100000 200000 400000 1000000" "INT STRING" "new";;
  alloc) HEAP=2500m T=200ms I=2 jmh alloc "BulkBench.(build|copy)$" -p impl=JDK,NEW -p keys=INT -p n=$SMALL -prof gc;;
  *) echo "unknown part"; exit 1;;
esac; done
