#!/usr/bin/env python3
"""usage: ab.py [--per-n] [--low] r1.json r2.json ... -> markdown pivot over rounds. Cell = median over the rounds of the median iteration, then the ratio to the first
implementation as the median of per-round ratios [lowest-highest round ratio]. A ratio range that spans 1.0 means: no reliable difference.
--low: the lower quartile of the iterations of a round instead of their median. Other users of the host only ever make us slower, often for a second or two, so
this filters them out. Use it with many short iterations (I=16 T=100ms bench/ab.sh ...), and only for benchmarks that do not allocate: in the others the slow
iterations may be those with the garbage collections."""
import json,sys,statistics as st
D={};impls=[]; files=[a for a in sys.argv[1:] if not a.startswith('--')]
for fi,f in enumerate(files):
    for r in json.load(open(f)):
        p=dict(r.get('params') or {}); im=p.pop('impl','?'); n=int(p.get('n',1)); b=r['benchmark'].split('.')[-1]
        d=n if '--per-n' in sys.argv and b not in ('getHit','getMiss','churn') and '.MapBench.' not in r['benchmark'] else 1
        k=(b,)+tuple(v for a,v in sorted(p.items()) if a!='n')+(n,)
        D.setdefault(k,{}).setdefault(im,{})[fi]=[x/d for fk in r['primaryMetric']['rawData'] for x in fk]
        if im not in impls: impls.append(im)
mid=(lambda x: sorted(x)[len(list(x))//4]) if '--low' in sys.argv else st.median
print('| case | '+' | '.join(impls)+' |'); print('|---|'+'---:|'*len(impls))
for k in sorted(D, key=lambda k: (k[0], k[1:-1], k[-1])):
    c=[]; base=D[k].get(impls[0],{})
    for im in impls:
        v=D[k].get(im)
        if not v: c.append(''); continue
        s=f"{st.median(mid(l) for l in v.values()):.2f}"
        if im!=impls[0] and base:
            q=[mid(v[i])/mid(base[i]) for i in v if i in base]; s+=f" **{st.median(q):.2f}x** [{min(q):.2f}-{max(q):.2f}]"
        c.append(s)
    print('| '+' '.join(map(str,k))+' | '+' | '.join(c)+' |')
