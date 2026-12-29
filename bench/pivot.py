#!/usr/bin/env python3
"""usage: pivot.py [--low] files...   -> small table with ratios only (second implementation / first one; lower is better), one row per n.
Files: JSON of ab.sh or text of gc.sh. A "~" before a ratio: the rounds disagree
whether it is above or below 1, so there is no reliable difference. --low: see ab.py."""
import json, statistics as st, sys
low = '--low' in sys.argv; args = [a for a in sys.argv[1:] if a != '--low']; D = {}; impls = []
mid = (lambda x: sorted(x)[len(x) // 4]) if low else st.median
for i, f in enumerate(args):
    if f.endswith('.json'):
        for r in json.load(open(f)):
            p = r.get('params') or {}; v = p['impl']; b = r['benchmark'].split('.')[-1]
            D.setdefault((b, p.get('keys', ''), int(p.get('n', 0))), {}).setdefault(v, {})[i] = mid([x for y in r['primaryMetric']['rawData'] for x in y])
            if v not in impls: impls.append(v)
    else:
        for l in open(f):
            v, n, k, m, t, *_ = l.split(); D.setdefault((m, k, int(n)), {}).setdefault(v, {})[i] = float(t)
            if v not in impls: impls.append(v)
ops = list(dict.fromkeys(k[0] for k in D)); keys = [k for k in ('INT', 'STRING') if any(x[1] == k for x in D)] or ['']
cols = [(o, k) for o in ops for k in keys]
print('| entries | ' + ' | '.join(f'{o} {k}'.strip() for o, k in cols) + ' |\n|---:|' + '---:|' * len(cols))
for n in sorted({k[2] for k in D}):
    c = []
    for o, k in cols:
        d = D.get((o, k, n))
        if not d: c.append(''); continue
        q = [d[impls[1]][i] / d[impls[0]][i] for i in d[impls[0]] if i in d[impls[1]]]
        c.append(('~' if min(q) < 1 < max(q) else '') + f'{st.median(q):.2f}')
    print(f'| {n:,} | ' + ' | '.join(c) + ' |')
