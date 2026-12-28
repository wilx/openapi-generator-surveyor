"""Check the supplement against the original survey and optional local inputs or runs."""
import argparse
import csv
import hashlib
import json
import posixpath
from collections import defaultdict
from pathlib import Path
from urllib.parse import unquote

from restore import HERE, confined, load, sources


def check(ok, context):
    if not ok:
        raise ValueError(f'Verification failed: {context}')


def rows(path):
    with (HERE / path).open(encoding='utf-8', newline='') as stream:
        return list(csv.DictReader(stream))


def verify_sources(root):
    entries = load('entries.json')
    deps = load('dependencies.json')
    original = load('../inputs.json')
    blocked = {r['definition']: r['case_id'] for r in rows('../cases.csv')
               if r['comparison'] == 'blocked'}
    check(len(blocked) == 204 and entries == {p: original[p] for p in blocked},
          'entry points must match the original blocked definitions')

    expected = defaultdict(dict)
    seen = set()
    for entry, path, url, sha in sources():
        if url:
            seen.add(url)
        expected[entry][path] = sha
        if root:
            file = confined(root, path)
            check(hashlib.sha256(file.read_bytes()).hexdigest() == sha, path)
    check(len(seen) == 3113 and seen == set(deps), 'dependency inventory')

    refs = rows('references.csv')
    check(len(refs) == 410 and {r['definition'] for r in refs} == set(blocked),
          'reference coverage')
    check(len({r['source'] for r in refs}) == 188, 'direct source count')
    for row in refs:
        api = row['definition']
        uri, _, fragment = row['ref'].partition('#')
        target = posixpath.normpath(posixpath.join(posixpath.dirname(api), uri))
        check(expected[api][target] == deps[row['source']] == row['sha256'], target)
        if root and fragment:
            doc = json.loads(confined(root, target).read_text(encoding='utf-8-sig'))
            check(doc['info']['version'] == Path(api).parent.name, target)
            for key in unquote(fragment).strip('/').split('/'):
                doc = doc[key.replace('~1', '/').replace('~0', '~')]
            check(isinstance(doc, dict), row['ref'])
    print('Verified 204 original entry points, 410 mappings and 3,113 dependency records.')
    if root:
        print('All staged files match their SHA-256 digests and all Azure pointers resolve.')
    return blocked, expected


def verify_results(run, blocked, expected):
    outcomes = rows('outcomes.csv')
    check(len(outcomes) == len(blocked) and
          {r['definition']: r['case_id'] for r in outcomes} == blocked, 'outcome coverage')
    diff = load('cli-diff.json')
    check(diff['sameToolsAndRunner'] and diff['counts'] == {'default': {'unchanged': 204}},
          'comparison totals')
    comparisons = {item['api']: item for item in diff['cases']}
    check(len(comparisons) == len(diff['cases']) == len(outcomes), 'comparison coverage')

    for build, metadata, side in [('release', 'baseline', 'stagesBefore'),
                                  ('local', 'candidate', 'stagesAfter')]:
        info = load(f'run/{build}/run.json')
        summary = load(f'run/{build}/summary.json')
        check(info == diff[metadata] == load(f'../{build}/run.json'), build)
        check(summary['compiled'] == summary['generated'] == summary['recorded']
              == summary['expected'] == 204 and summary['primary'] == {'PASS': 204}
              and not summary['retries'], f'{build} summary')
        if run:
            cases = run / build / 'cases'
            check({f.stem for f in cases.glob('*.json')} == set(blocked.values()),
                  f'{build} case IDs')
        for row in outcomes:
            api = row['definition']
            item = comparisons[api + ' [restclient-jackson]']
            check(item['change'] == 'unchanged' and item['attempt'] == 'default'
                  and not item['diagnosticDeltas'], api)
            check(int(row['dependencies']) == len(expected[api]) - 1, api)
            for stage in ('generation', 'compilation'):
                check(item[side][stage] == row[f'{build}_{stage}'] == 'PASS'
                      and not row[f'{build}_retry_{stage}'], api)
            if run:
                case = json.loads((cases / (row['case_id'] + '.json')).read_bytes())
                check(case['path'] == api and case['inputs']['contents'] == expected[api]
                      and not case['inputs']['remotes'], api)
                attempt, = case['attempts']
                check(attempt['mode'] == 'default' and
                      attempt['generation']['status'] == attempt['compilation']['status'] == 'PASS',
                      f'{build} {api}')
    print('Verified both builds and all 408 published outcomes.')
    if run:
        print('Local cases match the recorded inputs and stage outcomes.')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--inputs', type=Path, help='Also verify a restored input tree')
    parser.add_argument('--run', type=Path, help='Also check both raw runs under this directory')
    args = parser.parse_args()
    blocked, expected = verify_sources(args.inputs)
    verify_results(args.run, blocked, expected)
