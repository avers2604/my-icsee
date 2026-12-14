#!/usr/bin/env python3
"""Deterministic, incomplete CycloneDX inventory of resolved Maven components."""
import argparse
import json
import re
import sys
from pathlib import Path
from urllib.parse import quote

VARIANTS = ('debug', 'release', 'benchmark', 'benchmark-test')
COORD = re.compile(r'[A-Za-z0-9_.-]+:[A-Za-z0-9_.-]+:[A-Za-z0-9_.+~-]+')


def test_only(group, artifact):
    return (group == 'junit' or group == 'androidx.test' or
            group.startswith(('androidx.test.', 'androidx.benchmark')) or
            (group == 'org.jetbrains.kotlin' and artifact.startswith('kotlin-test')) or
            (group == 'org.jetbrains.kotlinx' and artifact.startswith('kotlinx-coroutines-test')))


def build_sbom(rows, variant, revision):
    if variant not in VARIANTS or not re.fullmatch(r'[0-9a-f]{40}', revision):
        raise ValueError('Invalid variant or source revision')
    if not 1 <= len(rows) <= 1000 or any(not COORD.fullmatch(row) for row in rows):
        raise ValueError('Invalid resolved Maven inventory')
    components = []
    seen = set()
    for row in sorted(set(rows)):
        group, artifact, version = row.split(':')
        key = (group, artifact)
        if key in seen:
            raise ValueError('Multiple versions in one resolved configuration')
        seen.add(key)
        if variant != 'benchmark-test' and test_only(group, artifact):
            raise ValueError('Test-only library in app runtime configuration: ' + group + ':' + artifact)
        purl = 'pkg:maven/' + quote(group, safe='') + '/' + quote(artifact, safe='') + '@' + quote(version, safe='')
        components.append({'type': 'library', 'bom-ref': purl, 'group': group,
                           'name': artifact, 'version': version, 'purl': purl})
    root = 'myicsee:' + variant + ':' + revision
    return {'$schema': 'http://cyclonedx.org/schema/bom-1.5.schema.json',
            'bomFormat': 'CycloneDX', 'specVersion': '1.5', 'version': 1,
            'metadata': {'component': {'type': 'application', 'bom-ref': root,
                                       'name': 'My iCSee ' + variant, 'version': revision},
                         'properties': [{'name': 'myicsee:inventory:scope', 'value': 'resolved external Maven coordinates only'},
                                        {'name': 'myicsee:source:revision', 'value': revision}]},
            'components': components,
            'compositions': [{'aggregate': 'incomplete', 'assemblies': [root]}]}


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('inventory', type=Path)
    parser.add_argument('variant', choices=VARIANTS)
    parser.add_argument('revision')
    parser.add_argument('output', type=Path)
    args = parser.parse_args(argv)
    try:
        if args.inventory.stat().st_size > 256 * 1024:
            raise ValueError('Inventory too large')
        rows = [line.strip() for line in args.inventory.read_text(encoding='utf-8').splitlines() if line.strip()]
        bom = build_sbom(rows, args.variant, args.revision)
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(json.dumps(bom, indent=2, sort_keys=True) + '\n', encoding='utf-8')
        print(f'{args.variant}: {len(bom["components"])} Maven components')
    except (OSError, ValueError) as error:
        print(f'SBOM generation failed: {type(error).__name__}', file=sys.stderr)
        return 2
    return 0


if __name__ == '__main__':
    sys.exit(main())
