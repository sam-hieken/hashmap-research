#!/usr/bin/env python3
"""usage: live.py run <file> <rounds> "<impls>" "<keys>" "<collectors>" [n] [updates]    e.g. bench/live.py run results/x.txt 1 "JDK NEW" INT "G1 Parallel"
          live.py table "<impls>" <file>...
What a large live map costs the garbage collector (bench.LiveMap): time and CPU time of a collection of the whole heap, and pauses while the map is modified.
Collectors: G1, G1mark (whole-heap marking runs concurrently, only the gc phase), Parallel, Serial, Z. Heap: env HEAP, default 5g. Other JVM: env JAVA."""
import os, re, statistics as st, subprocess, sys, tempfile

def run(out, rounds, impls, keys, gcs, n='10000000', updates='20000000'):
    os.chdir(os.path.dirname(os.path.abspath(__file__)) + '/..')
    env = {k: v for k, v in os.environ.items() if k not in ('JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS')}
    heap, log = env.get('HEAP', '5g'), tempfile.mktemp('.gclog')
    for _ in range(int(rounds)):
        for g in gcs.split():
            for k in keys.split():
                for v in impls.split():
                    flags = ['-XX:+UseG1GC', '-XX:+ExplicitGCInvokesConcurrent'] if g == 'G1mark' else [f'-XX:+Use{g}GC']
                    p = subprocess.run([env.get('JAVA', 'java'), f'-Xms{heap}', f'-Xmx{heap}', '-XX:+AlwaysPreTouch', *flags, f'-Xlog:gc,gc+phases:file={log}:uptime:filecount=0',
                        '-cp', env.get('CP', 'target/fast:target/variants:target/deps.jar'), 'bench.LiveMap', v, n, k, '0' if g == 'G1mark' else updates],
                        env=env, capture_output=True, text=True)
                    if p.returncode: sys.exit(p.stdout + p.stderr)
                    pauses = [(float(m[1]) * 1000, float(m[2])) for m in (re.match(r'\[([\d.]+)s\].*\bPause .* ([\d.]+)ms$', l) for l in open(log)) if m]
                    os.remove(log)
                    with open(out, 'a') as f:
                        for l in p.stdout.splitlines():
                            w = l.split()
                            if w[0] == 'used': f.write(f'{g} {k} {v} used {w[1]}\n'); continue
                            x = [d for t, d in pauses if float(w[1]) - 5 <= t <= float(w[2]) + 5]
                            f.write(f'{g} {k} {v} {w[0]} {w[3]} {w[4]} {len(x)} {sum(x):.1f} {max(x, default=0):.1f}\n')

def table(impls, *files):
    D = {}; impls = impls.split()
    for f in files:
        for l in open(f):
            g, k, v, phase, *x = l.split()
            D.setdefault((phase, g, k), {}).setdefault(v, []).append([float(y) for y in x])
    def cells(d, i, unit=1, digits=0):
        m = {v: st.median(x[i] for x in d[v]) / unit for v in impls}
        return ' / '.join(f'{m[v]:.{digits}f}' for v in impls) + (f' (**{m[impls[1]] / m[impls[0]]:.2f}x**)' if m[impls[0]] else '')
    print(f"\nEvery cell: {' / '.join(impls)}, median of all runs.\n\n| whole heap | time, ms | CPU time, ms | longest pause, ms | memory in use, MB |\n|---|---:|---:|---:|---:|")
    for k in D:
        if k[0] == 'gc': print(f"| {k[1]} {k[2]} | {cells(D[k], 0)} | {cells(D[k], 1)} | {cells(D[k], 4, 1, 1)} | {cells(D[('used',) + k[1:]], 0)} |")
    print('\n| modifying | time, s | CPU time, s | number of pauses | pauses in total, ms | longest pause, ms |\n|---|---:|---:|---:|---:|---:|')
    for k in sorted(D):
        if k[0] in ('values', 'churn'): print(f"| {' '.join(k)} | {cells(D[k], 0, 1000, 1)} | {cells(D[k], 1, 1000, 1)} | {cells(D[k], 2)} | {cells(D[k], 3)} | {cells(D[k], 4, 1, 1)} |")

if len(sys.argv) > 2 and sys.argv[1] in ('run', 'table'): globals()[sys.argv[1]](*sys.argv[2:])
else: sys.exit(__doc__)
