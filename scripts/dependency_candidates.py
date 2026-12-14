"""Check candidate Gradle lock coverage and SHA-256 metadata shape, not authenticity."""
import argparse
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

COORD = re.compile(r'[A-Za-z0-9_.-]+:[A-Za-z0-9_.-]+:[A-Za-z0-9_.+~-]+')
NS = '{https://schema.gradle.org/dependency-verification}'
CONFIGS = ('debugRuntimeClasspath', 'releaseRuntimeClasspath')


def require(condition, message):
    if not condition:
        raise ValueError(message)


def validate_locks(text, debug, release):
    expected = dict(zip(CONFIGS, (debug, release)))
    require(all(expected.values()), 'Empty runtime inventory')
    actual = {name: set() for name in CONFIGS}
    seen = set()
    for line in text.splitlines():
        if not line.strip() or line.startswith('#'):
            continue
        coord, sep, names = line.partition('=')
        require(sep and coord not in seen, 'Invalid or duplicate lock row')
        seen.add(coord)
        configs = names.split(',') if names else []
        require(len(configs) == len(set(configs)) and set(configs) <= set(CONFIGS), 'Unexpected lock configuration')
        if coord == 'empty':
            require(not configs, 'Unexpected empty runtime configuration')
            continue
        require(COORD.fullmatch(coord) and configs, 'Invalid lock coordinate')
        for config in configs:
            actual[config].add(coord)
    require(actual == expected, 'Lock coverage differs from resolved inventories')
    return len(actual[CONFIGS[0]] | actual[CONFIGS[1]])


def validate_checksums(raw):
    require(0 < len(raw) <= 16 * 1024 * 1024, 'Invalid metadata size')
    # Gradle produces UTF-8. Reject alternative encodings, DTDs and entity declarations.
    text = raw.decode('utf-8-sig')
    require('\x00' not in text and '<!DOCTYPE' not in text.upper() and '<!ENTITY' not in text.upper(), 'Unsafe XML')
    root = ET.fromstring(text)
    require(root.tag == NS+'verification-metadata', 'Unexpected metadata root')
    require([el.tag for el in root] == [NS+'configuration', NS+'components'], 'Unexpected metadata sections')
    config, components = root
    require(config.findtext(NS+'verify-metadata') == 'true' and config.findtext(NS+'verify-signatures') == 'false', 'Unexpected verification mode')
    allowed = {NS+'verify-metadata', NS+'verify-signatures', NS+'trusted-artifacts'}
    require(len({el.tag for el in config}) == len(config), 'Duplicate configuration field')
    require(all(el.tag in allowed and not len(el) and not el.attrib for el in config), 'Unexpected trust exceptions')
    count = 0
    seen = set()
    for component in components:
        require(component.tag == NS+'component', 'Unexpected component element')
        coord = ':'.join(component.get(k, '') for k in ('group','name','version'))
        require(COORD.fullmatch(coord) and coord not in seen and len(component)>0, 'Invalid component')
        seen.add(coord)
        artifacts = set()
        for artifact in component:
            name = artifact.get('name', '')
            require(artifact.tag == NS+'artifact' and name and name not in artifacts and '/' not in name and '\\' not in name, 'Invalid artifact')
            artifacts.add(name)
            require(len(artifact)==1 and artifact[0].tag == NS+'sha256', 'Expected one SHA-256 per artifact')
            digest = artifact[0]
            require(re.fullmatch(r'[0-9a-f]{64}', digest.get('value','')) and not len(digest), 'Invalid SHA-256')
            count += 1
    require(count>0, 'Empty checksum metadata')
    return len(seen), count


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('lock', type=Path)
    parser.add_argument('debug', type=Path)
    parser.add_argument('release', type=Path)
    parser.add_argument('metadata', type=Path)
    args = parser.parse_args()
    try:
        def inventory(path):
            rows = set(path.read_text(encoding='utf-8').splitlines())
            require(0<len(rows)<=1000 and all(COORD.fullmatch(r) for r in rows), 'Invalid runtime inventory')
            return rows
        locked = validate_locks(args.lock.read_text(encoding='utf-8'), inventory(args.debug), inventory(args.release))
        require(args.metadata.stat().st_size <= 16*1024*1024, 'Metadata too large')
        components, artifacts = validate_checksums(args.metadata.read_bytes())
    except (OSError, ValueError, ET.ParseError) as error:
        print('Candidate validation failed: '+str(error), file=sys.stderr)
        return 1
    print(f'UNTRUSTED CANDIDATE: {locked} runtime coordinates locked; {components} metadata components, {artifacts} SHA-256 entries. Independent provenance review required.')
    return 0


if __name__ == '__main__':
    sys.exit(main())
