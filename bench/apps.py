#!/usr/bin/env python3
"""usage: apps.py share <file> <program>...            how much time each program spends in HashMap, on the unpatched JDK
          apps.py run <file> <rounds> <program>...     time on the unpatched and the patched JDK, alternating; the order is reversed in every other round
          apps.py table <file>...
Programs: javac-once (one compilation of Guava, a new JVM), javac-warm (the same 14 times in one JVM, as build daemons do), or a Renaissance benchmark.
Needs jdkpatch/build.sh, jdkpatch/realworld.sh compare (for the sources) and bench/setup-tools.sh renaissance."""
import glob, os, re, resource, statistics as st, subprocess, sys, tempfile, time
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__))); W = ROOT + '/target/jdkpatch/work/realworld'
JDK = {'JDK': ROOT + '/target/jdkpatch/image-unpatched', 'NEW': ROOT + '/target/jdkpatch/image'}
REPS = {'scrabble': 60, 'rx-scrabble': 60, 'future-genetic': 40, 'akka-uct': 14, 'mnemonics': 12, 'par-mnemonics': 12, 'dotty': 30, 'finagle-chirper': 40, 'finagle-http': 14, 'reactors': 8, 'movie-lens': 10,
        'db-shootout': 10, 'neo4j-analytics': 12, 'chi-square': 30, 'dec-tree': 25, 'als': 20, 'naive-bayes': 20, 'log-regression': 20, 'gauss-mix': 25, 'page-rank': 14, 'philosophers': 25,
        'scala-doku': 14, 'scala-kmeans': 40, 'scala-stm-bench7': 40, 'fj-kmeans': 20}

def start(program, jdk, extra=(), reps=None):
    """Returns the times of the iterations in ms, and the CPU time of the whole program in s."""
    env = {k: v for k, v in os.environ.items() if k not in ('JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS')}
    with tempfile.TemporaryDirectory(dir=ROOT + '/target') as d:
        cp = ':'.join(glob.glob(W + '/libs/*.jar')); java = [JDK[jdk] + '/bin/java', '-Xms3g', '-Xmx3g', '-XX:+AlwaysPreTouch', *extra]
        if program == 'javac-once':
            cmd = [JDK[jdk] + '/bin/javac', '-J-Xms3g', '-J-Xmx3g', *('-J' + e for e in extra), '-d', d, '-cp', cp, '-g', '-proc:none', '-nowarn', '-XDsuppressNotes', '-encoding', 'utf8', '@' + W + '/out/unpatched/guava.files']
        elif program == 'javac-warm':
            cmd = [*java, ROOT + '/bench/apps/JavacLoop.java', str(reps or 14), d, cp, W + '/out/unpatched/guava.files']
        else:
            cmd = [*java, '-jar', ROOT + '/target/tools/renaissance/renaissance.jar', '-r', str(reps or REPS[program]), '--no-forced-gc', '--scratch-base', d, '--csv', d + '/r.csv', program]
        c = resource.getrusage(resource.RUSAGE_CHILDREN); t = time.time()
        p = subprocess.run(cmd, env=env, capture_output=True, text=True, cwd=d)
        t = time.time() - t; u = resource.getrusage(resource.RUSAGE_CHILDREN)
        if p.returncode: sys.exit(f'{program} failed:\n{p.stdout[-2000:]}\n{p.stderr[-2000:]}')
        if program == 'javac-once': times = [t * 1000]
        elif program == 'javac-warm': times = [float(x) for x in re.findall(r'^ms (\d+)', p.stdout, re.M)]
        else:
            rows = [l.split(',') for l in open(d + '/r.csv').read().splitlines()]; i = rows[0].index('duration_ns'); times = [float(r[i]) / 1e6 for r in rows[1:]]
        return times, u.ru_utime + u.ru_stime - c.ru_utime - c.ru_stime

def share(out, *programs):
    for p in programs:
        with tempfile.TemporaryDirectory(dir=ROOT + '/target') as d:
            start(p, 'JDK', [f'-XX:StartFlightRecording=filename={d}/x.jfr,settings=profile'], None if p == 'javac-once' else max(4, (REPS.get(p, 12) + 1) // 2))
            r = subprocess.run([JDK['JDK'] + '/bin/java', ROOT + '/bench/apps/Share.java', d + '/x.jfr'], capture_output=True, text=True)
        with open(out, 'a') as f: f.write(f'{p} {r.stdout or r.stderr}')

def run(out, rounds, *programs):
    for r in range(int(rounds)):
        for p in programs:
            for j in list(JDK)[::1 if r % 2 == 0 else -1]:
                times, cpu = start(p, j)
                with open(out, 'a') as f: f.write(f"{p} {j} {cpu:.2f} {' '.join(f'{x:.1f}' for x in times)}\n")

def mean(x): return st.mean(sorted(x)[:max(1, len(x) * 9 // 10)])

def table(*files):
    """Time = mean of the second half of the iterations, after the compiler has done its work, without the slowest tenth (other users of the host). Not the median:
    that would leave out most garbage collections. Renaissance collects before every iteration unless told not to; then chance decides which map needs a
    collection more: HashMap allocated 1785 MB per iteration of scrabble, G1 collected after 1842 MB, ours needed 1911 MB."""
    D = {}
    for f in files:
        for l in open(f):
            p, j, cpu, *x = l.split(); x = [float(y) for y in x]; D.setdefault(p, {}).setdefault(j, []).append((mean(x[len(x) // 2:]), float(cpu)))
    print('| program | rounds | JDK, ms | NEW, ms | time NEW/JDK | CPU time NEW/JDK |\n|---|---:|---:|---:|---:|---:|')
    for p, d in D.items():
        c = []
        for i in 0, 1:
            q = [a[i] / b[i] for a, b in zip(d['NEW'], d['JDK'])]; c.append(f'**{st.median(q):.3f}** [{min(q):.2f}-{max(q):.2f}]')
        print(f"| {p} | {len(q)} | {st.median(a[0] for a in d['JDK']):.0f} | {st.median(a[0] for a in d['NEW']):.0f} | {c[0]} | {c[1]} |")

if len(sys.argv) > 2 and sys.argv[1] in ('share', 'run', 'table'): globals()[sys.argv[1]](*sys.argv[2:])
else: sys.exit(__doc__)
