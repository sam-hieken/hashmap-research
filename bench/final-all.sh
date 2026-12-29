#!/bin/bash
# usage: bench/final-all.sh       All parts of bench/final.sh, round by round, about 3.5 hours. After every round the results are committed and pushed.
cd "$(dirname "$0")/.."
for r in 1 2 3 4 5; do
  parts="lookups builds bulk workloads"; [ $r -le 3 ] && parts="lookups builds bulk workloads big collectors gcbuilds"; [ $r = 1 ] && parts="$parts alloc"
  for p in $parts; do echo "$(date +%T) round $r $p"; bench/final.sh "$p" $r $r || echo "FAILED: round $r $p"; done
  git add results/final && git commit -q -m "Final benchmarks: raw data of round $r

Co-Authored-By: Claude Opus 5.6 <noreply@anthropic.com>
Claude-Session: https://claude.ai/code/session_01BPWrfio1atZVULrdHecU1X" -- results/final && git push -q origin main
done
echo "$(date +%T) done"
