#!/usr/bin/env python3
"""usage: table.py result.json [--per-n]  -> markdown pivot: rows = benchmark/keys/n, columns = impl. ratio vs first column in ()."""
import json,sys
rows={};impls=[]
for f in [a for a in sys.argv[1:] if not a.startswith('--')]:
    for r in json.load(open(f)):
        p=dict(r.get('params') or {}); im=p.pop('impl','?'); n=int(p.get('n',1)); b=r['benchmark'].split('.')[-1]
        s=r['primaryMetric']['score']; e=r['primaryMetric']['scoreError']
        if '--per-n' in sys.argv and b not in ('getHit','getMiss','churn'): s/=n; e=float(e)/n if e!='NaN' else 0
        k=(b,)+tuple(v for a,v in sorted(p.items()) if a!='n')+(n,)
        rows.setdefault(k,{})[im]=(s,e); 
        if im not in impls: impls.append(im)
print('| case | '+' | '.join(impls)+' |'); print('|---|'+'---:|'*len(impls))
for k in sorted(rows):
    base=rows[k].get(impls[0],(None,))[0]; c=[]
    for im in impls:
        v=rows[k].get(im)
        c.append('' if v is None else f"{v[0]:.2f}"+('' if im==impls[0] or not base else f" ({v[0]/base:.2f}x)"))
    print('| '+' '.join(map(str,k))+' | '+' | '.join(c)+' |')
