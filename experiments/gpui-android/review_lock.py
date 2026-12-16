"""Read exact GPUI candidate evidence; no dependency execution or compilation."""
import argparse
import collections
import hashlib
import io
import json
from pathlib import Path
import re
import time
import tomllib
import urllib.error
import urllib.request
import zipfile
from dependency_routes import dependency_routes

ARCHIVE_SHA = '029da4ceea8f38784e781ef41014f687b06917b61a05c00509a8e7a74a93633d'
LOCK_SHA = '3ace250b010247c386e80e8655f9a486eb3043456745646f3017354b23e28e3c'
REGISTRY = 'registry+https://github.com/rust-lang/crates.io-index'
GIT = {
    'git+https://github.com/longbridge/gpui-kit?rev=7d9efcd2069f9eaa6eb3ba6345aac4aa7d87c9f7#7d9efcd2069f9eaa6eb3ba6345aac4aa7d87c9f7',
    'git+https://github.com/longbridge/gpui-mobile?rev=0b882efdac7f524e0bb0b1d4c886b2aa752f9f20#0b882efdac7f524e0bb0b1d4c886b2aa752f9f20',
}


def require(condition, reason):
    if not condition:
        raise ValueError(reason)


def key(package):
    return package['name'], package['version'], package.get('source')


def registry_queries(packages):
    pairs = set()
    for p in packages:
        source = p.get('source')
        if source is None or source in GIT:
            continue
        require(source == REGISTRY, 'Unknown package source')
        require(re.fullmatch('[a-f0-9]{64}', p.get('checksum', '')), 'Missing registry checksum')
        pairs.add((p['name'], p['version']))
    return [{'package': {'ecosystem': 'crates.io', 'name': n}, 'version': v} for n, v in sorted(pairs)]


def validate_archive(data):
    require(hashlib.sha256(data).hexdigest() == ARCHIVE_SHA, 'Unexpected artifact digest')
    with zipfile.ZipFile(io.BytesIO(data)) as archive:
        require(set(archive.namelist()) == {'Cargo.lock', 'metadata.json', 'inventory.json', 'toolchain.txt'}, 'Unexpected artifact contents')
        lock_bytes = archive.read('Cargo.lock')
        require(hashlib.sha256(lock_bytes).hexdigest() == LOCK_SHA, 'Unexpected lock digest')
        lock = tomllib.loads(lock_bytes.decode())['package']
        metadata = json.loads(archive.read('metadata.json'))
    all_queries = registry_queries(lock)
    locked = {key(p): p for p in lock}
    packages = {p['id']: p for p in metadata['packages']}
    nodes = metadata['resolve']['nodes']
    graph = [packages[n['id']] for n in nodes]
    require(all(key(p) in locked for p in graph), 'Graph not represented in lock')
    require([p['name'] for p in graph if p['source'] is None] == ['myicsee-gpui-lab'], 'Unexpected local crate')
    queries = registry_queries([locked[key(p)] for p in graph])
    licenses = collections.Counter(p['license'] or 'UNDECLARED' for p in graph if p['source'] is not None)
    features = {packages[n['id']]['name']: n['features'] for n in nodes if packages[n['id']]['name'] in {'gpui-pre', 'gpui-pre-mobile', 'gpui-kit', 'wgpu'}}
    require(features.get('gpui-pre-mobile') == [], 'Mobile default features unexpectedly enabled')
    require(features.get('gpui-kit') == ['component'], 'Unexpected Kit features')
    report = {
        'archive_sha256': ARCHIVE_SHA, 'lock_sha256': LOCK_SHA,
        'lock_packages': len(lock), 'lock_registry_packages': len(all_queries),
        'android_graph_packages': len(graph), 'android_registry_packages': len(queries),
        'git_sources': sorted({p['source'] for p in graph if p['source'] in GIT}),
        'license_declarations': dict(sorted(licenses.items())), 'selected_features': features,
        'status': 'REVIEW_REQUIRED', 'build_authorized': False,
    }
    return report, queries


def findings(queries, response):
    results = response.get('results')
    require(isinstance(results, list) and len(results) == len(queries), 'Incomplete OSV response')
    hits = []
    for query, result in zip(queries, results):
        require(isinstance(result, dict) and not result.get('next_page_token') and not result.get('error'), 'Unresolved OSV result')
        vulns = result.get('vulns', [])
        require(isinstance(vulns, list) and all(isinstance(v, dict) and isinstance(v.get('id'), str) and v['id'] for v in vulns), 'Invalid OSV vulnerability result')
        if vulns:
            hits.append({'query': query, 'ids': sorted({v['id'] for v in vulns})})
    return hits


def osv_query(queries):
    hits = []
    for start in range(0, len(queries), 100):
        batch = queries[start:start+100]
        req = urllib.request.Request('https://api.osv.dev/v1/querybatch', json.dumps({'queries': batch}).encode(), {'Content-Type': 'application/json'})
        for attempt in range(3):
            try:
                with urllib.request.urlopen(req, timeout=30) as response:
                    hits.extend(findings(batch, json.load(response)))
                break
            except (urllib.error.URLError, TimeoutError):
                if attempt == 2:
                    raise
                time.sleep(2**attempt)
    return hits


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('archive', type=Path)
    parser.add_argument('output', type=Path)
    parser.add_argument('--osv', action='store_true')
    args = parser.parse_args()
    data = args.archive.read_bytes()
    report, queries = validate_archive(data)
    report['osv_status'] = 'NOT_RUN'
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, indent=2)+'\n')
    if args.osv:
        hits = osv_query(queries + [{'commit': source.rsplit('#', 1)[1]} for source in report['git_sources']])
        report['osv_status'] = 'MATCHES' if hits else 'NO_MATCHES'
        report['osv_matches'] = hits
        with zipfile.ZipFile(io.BytesIO(data)) as archive:
            metadata = json.loads(archive.read('metadata.json'))
        report['dependency_routes'] = dependency_routes(metadata, hits)
        args.output.write_text(json.dumps(report, indent=2)+'\n')
    print(json.dumps(report, indent=2))


if __name__ == '__main__':
    main()
