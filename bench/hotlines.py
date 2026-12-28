#!/usr/bin/env python3
"""usage: hotlines.py <jmh -prof perfasm output> [top]   Sums the profile per innermost Java source line (approximate: an instruction is attributed to the next
debug information in the listing, and timer-based samples skid)."""
import re,sys,collections
L=open(sys.argv[1]).read().split('....[Hottest Regions]')[0].split('\n'); top=int(sys.argv[2]) if len(sys.argv)>2 else 25
D=collections.Counter(); pend=0; first=False; tot=0
for l in L:
    if l.startswith('....[Hottest Region') : pend=0
    m=re.match(r'\s+(\d+\.\d+)%\s.*0x[0-9a-f]+:',l)
    if m: pend+=float(m[1]); tot+=float(m[1])
    c=re.search(r'; - (?:\(reexecute\) )?(\S+)::(\S+?)@(-?\d+) \(line (\d+)\)',l)
    if c and pend: D[f"{c[1].split('.')[-1]}::{c[2]}:{c[4]}"]+=pend; pend=0
print(f"in listed regions: {tot:.0f}%")
for k,v in D.most_common(top): print(f"{v:6.2f}%  {k}")
