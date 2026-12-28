#!/usr/bin/env python3
"""usage: ab.py [--per-n] r1.json r2.json ... -> markdown pivot over rounds. Cell = median of all iterations, then the ratio to the first
implementation as the median of per-round ratios [lowest-highest round ratio]. A ratio range that spans 1.0 means: no reliable difference."""
import json,sys,statistics as st
D={};impls=[]; files=[a for a in sys.argv[1:] if not a.startswith('--')]
for fi,f in enumerate(files):
    for r in json.load(open(f)):
        p=dict(r.get('params') or {}); im=p.pop('impl','?'); n=int(p.get('n',1)); b=r['benchmark'].split('.')[-1]
        d=n if '--per-n' in sys.argv and b not in ('getHit','getMiss','churn') and '.MapBench.' not in r['benchmark'] else 1
        k=(b,)+tuple(v for a,v in sorted(p.items()) if a!='n')+(n,)
        D.setdefault(k,{}).setdefault(im,{})[fi]=[x/d for fk in r['primaryMetric']['rawData'] for x in fk]
        if im not in impls: impls.append(im)
print('| case | '+' | '.join(impls)+' |'); print('|---|'+'---:|'*len(impls))
for k in sorted(D):
    c=[]; base=D[k].get(impls[0],{})
    for im in impls:
        v=D[k].get(im)
        if not v: c.append(''); continue
        s=f"{st.median(x for l in v.values() for x in l):.2f}"
        if im!=impls[0] and base:
            q=[st.median(v[i])/st.median(base[i]) for i in v if i in base]; s+=f" **{st.median(q):.2f}x** [{min(q):.2f}-{max(q):.2f}]"
        c.append(s)
    print('| '+' '.join(map(str,k))+' | '+' | '.join(c)+' |')
