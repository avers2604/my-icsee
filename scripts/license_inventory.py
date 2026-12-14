#!/usr/bin/env python3
"""Review-only license declarations from resolved public Maven POM files."""
import argparse
import hashlib
import json
import re
import sys
import xml.etree.ElementTree as ET
from collections import Counter
from pathlib import Path

MAX_POM = 1024 * 1024
COORD = re.compile(r'[A-Za-z0-9_.-]+:[A-Za-z0-9_.-]+:[A-Za-z0-9_.+~-]+')
NS = '{http://maven.apache.org/POM/4.0.0}'
NAMES = {
    'apache license, version 2.0': 'Apache-2.0', 'apache license version 2.0': 'Apache-2.0',
    'the apache software license, version 2.0': 'Apache-2.0', 'apache 2.0': 'Apache-2.0',
    'apache-2.0': 'Apache-2.0', 'mit': 'MIT', 'mit license': 'MIT', 'the mit license': 'MIT',
    'bsd-2-clause': 'BSD-2-Clause', 'bsd-3-clause': 'BSD-3-Clause',
}
URLS = {
    'www.apache.org/licenses/license-2.0': 'Apache-2.0',
    'www.apache.org/licenses/license-2.0.txt': 'Apache-2.0',
    'apache.org/licenses/license-2.0': 'Apache-2.0',
    'opensource.org/licenses/mit': 'MIT', 'opensource.org/license/mit': 'MIT',
    'opensource.org/licenses/bsd-2-clause': 'BSD-2-Clause',
    'opensource.org/licenses/bsd-3-clause': 'BSD-3-Clause',
}


def valid_coord(coord):
    return bool(COORD.fullmatch(coord)) and all(part not in ('.', '..') for part in coord.split(':'))


def pom_filename(coord):
    if not valid_coord(coord):
        raise ValueError('Invalid coordinate')
    return hashlib.sha256(coord.encode('ascii')).hexdigest() + '.pom'


def inspect_pom(coord, raw):
    result = {'coordinate': coord, 'status': 'missing_pom', 'declarations': []}
    if raw is None:
        return result
    result['status'] = 'invalid_pom'
    if not 0 < len(raw) <= MAX_POM:
        return result
    try:
        text = raw.decode('utf-8-sig')
        if '\x00' in text or '<!DOCTYPE' in text.upper() or '<!ENTITY' in text.upper():
            return result
        root = ET.fromstring(text)
        if root.tag not in ('project', NS + 'project'):
            return result
        ns = NS if root.tag.startswith(NS) else ''
        def field(node, name):
            if node is None:
                return ''
            elements = node.findall(ns + name)
            if not elements:
                return ''
            if len(elements) != 1 or len(elements[0]):
                raise ValueError('Ambiguous field')
            value = (elements[0].text or '').strip()
            if len(value) > 1024 or any(ord(c) < 32 or ord(c) == 127 for c in value):
                raise ValueError('Invalid field')
            return value
        parents = root.findall(ns + 'parent')
        if len(parents) > 1:
            return result
        parent = parents[0] if parents else None
        actual = ':'.join((field(root, 'groupId') or field(parent, 'groupId'),
                           field(root, 'artifactId'), field(root, 'version') or field(parent, 'version')))
        if actual != coord:
            result['status'] = 'coordinate_unverified'
            return result
        containers = root.findall(ns + 'licenses')
        if len(containers) > 1:
            return result
        entries = containers[0].findall(ns + 'license') if containers else []
        if len(entries) > 16:
            return result
        if not entries:
            result['status'] = 'no_direct_license'
            return result
        declarations = []
        for entry in entries:
            name, url = field(entry, 'name'), field(entry, 'url')
            by_name = NAMES.get(name.lower())
            by_url = URLS.get(re.sub(r'^https?://', '', url.lower()).rstrip('/')) if url.startswith(('https://', 'http://')) else None
            candidate = (by_name or by_url) if (not name or by_name) and (not url or by_url) and (not by_name or not by_url or by_name == by_url) else None
            declarations.append({'name': name, 'url': url, 'spdx_candidate': candidate})
        result['declarations'] = declarations
        result['status'] = 'declared_candidate' if len(declarations) == 1 and declarations[0]['spdx_candidate'] else 'review_required'
        return result
    except (UnicodeError, ValueError, ET.ParseError):
        return result


def make_report(rows, variant, revision, load):
    if variant not in ('debug', 'release') or not re.fullmatch(r'[0-9a-f]{40}', revision):
        raise ValueError('Invalid variant or revision')
    if not 1 <= len(rows) <= 1000 or not all(valid_coord(row) for row in rows):
        raise ValueError('Invalid inventory')
    unique = sorted(set(rows))
    if len({r.rsplit(':', 1)[0] for r in unique}) != len(unique):
        raise ValueError('Multiple versions in one configuration')
    components = [inspect_pom(coord, load(coord)) for coord in unique]
    return {'variant': variant, 'revision': revision, 'status': 'review_required',
            'scope': 'Direct POM declarations only; no legal or redistribution approval',
            'counts': dict(sorted(Counter(c['status'] for c in components).items())), 'components': components}


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('inventory', type=Path)
    parser.add_argument('pom_dir', type=Path)
    parser.add_argument('variant', choices=('debug', 'release'))
    parser.add_argument('revision')
    parser.add_argument('output', type=Path)
    args = parser.parse_args(argv)
    try:
        if args.inventory.stat().st_size > 256 * 1024:
            raise ValueError('Inventory too large')
        def load(coord):
            path = args.pom_dir / pom_filename(coord)
            try:
                with path.open('rb') as handle:
                    return handle.read(MAX_POM + 1)
            except FileNotFoundError:
                return None
        rows = [r.strip() for r in args.inventory.read_text(encoding='utf-8').splitlines() if r.strip()]
        report = make_report(rows, args.variant, args.revision, load)
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(json.dumps(report, indent=2, sort_keys=True) + '\n', encoding='utf-8')
        print(args.variant + ': ' + json.dumps(report['counts'], sort_keys=True))
    except (OSError, ValueError) as error:
        print('License inventory failed: ' + type(error).__name__, file=sys.stderr)
        return 2
    return 0


if __name__ == '__main__':
    sys.exit(main())
