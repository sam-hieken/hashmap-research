#!/bin/bash
# usage: bench/run.sh <result-name> <jmh args...>   (results go to results/<name>.json; proxies stripped from the JVM env)
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS
cd "$(dirname "$0")/.." && exec java -cp target/fast:target/variants:target/deps.jar org.openjdk.jmh.Main -rf json -rff "results/$1.json" -foe true "${@:2}"
