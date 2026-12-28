#!/bin/bash
# Memory per map, measured with JOL -> results/footprint.md. No timing involved, so it may run next to other work. About 30 s, 6 GB.
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS; cd "$(dirname "$0")/.."; j() { java -Xmx3g "$@" -Djol.magicFieldOffset=true -cp target/fast:target/deps.jar proto.Footprint 2>/dev/null | grep -v WARNING; }
j > target/fp.std & j -XX:+UseCompactObjectHeaders > target/fp.coh & wait
{ echo "# Memory per map"; echo
  echo "Bytes without keys and values, for maps that grew from empty (\`bench/footprint.sh\`). research.HashMap has two fields more than it would have in \`java.util\`"
  echo "(AbstractMap's view fields are not accessible to it), so its numbers are 8 bytes too high per map. The worst case for both is just after a resize (13, 25, 49, ... entries)."
  echo; echo "## Default object layout (compressed oops)"; echo; cat target/fp.std; echo; echo "## With -XX:+UseCompactObjectHeaders"; echo; cat target/fp.coh; } > results/footprint.md
