#!/usr/bin/env python3
"""usage: gc.py "JDK NEW" files...   -> table of the measurements of bench/gc.sh, all rounds together"""
import sys, statistics as st
D={}; impls=sys.argv[1].split()
for l in (l for f in sys.argv[2:] for l in open(f)):
    v,n,k,m,t,p,c=l.split(); D.setdefault((m,k,int(n)),{}).setdefault(v,[]).append((float(t),float(p)))
print('| case | '+' | '.join(impls)+' |\n|---|'+'---:|'*len(impls))
for k in sorted(D):
    c=[]
    for v in impls:
        x=D[k][v]; s=f"{st.median(t for t,_ in x):.0f} ({st.median(p for _,p in x):.0f})"
        if v!=impls[0]:
            q=[a[0]/b[0] for a,b in zip(x,D[k][impls[0]])]; s+=f" **{st.median(q):.2f}x** [{min(q):.2f}-{max(q):.2f}]"
        c.append(s)
    print('| '+' '.join(map(str,k))+' | '+' | '.join(c)+' |')
