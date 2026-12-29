import json, statistics, sys
for b in json.load(open(sys.argv[2]))['benchmarks']:
    for k, m in b['metrics'].items():
        r = sorted(m['runs'])
        z = f"MESSUNG {sys.argv[1]} | {b['name']} | {k} | Median {statistics.median(r):.0f} ms | min {r[0]:.0f} | {' '.join(f'{x:.0f}' for x in r)}"
        print(z); open('/tmp/messung.txt', 'a').write(z + '\n')
