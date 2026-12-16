"""Trace advisory matches through resolved metadata, not a compiled dependency graph."""
from collections import deque

REGISTRY = 'registry+https://github.com/rust-lang/crates.io-index'


def dependency_routes(metadata, hits):
    packages = {p['id']: p for p in metadata['packages']}
    resolution = metadata['resolve']
    edges = {n['id']: sorted(set(n['dependencies'])) for n in resolution['nodes']}
    root = resolution['root']
    if root not in edges or any(i not in packages for i in edges):
        raise ValueError('Missing resolved package or root')
    if any(d not in edges for children in edges.values() for d in children):
        raise ValueError('Unresolved dependency edge')
    previous = {root: None}
    queue = deque([root])
    while queue:
        parent = queue.popleft()
        for child in edges[parent]:
            if child not in previous:
                previous[child] = parent
                queue.append(child)
    parents = {i: [] for i in previous}
    for parent in sorted(previous):
        for child in edges[parent]:
            parents[child].append(parent)

    def matches(p, query):
        source = p.get('source') or ''
        if 'commit' in query:
            return source.startswith('git+') and source.rsplit('#', 1)[-1] == query['commit']
        q = query.get('package', {})
        return (q.get('ecosystem') == 'crates.io' and source == REGISTRY
                and p['name'] == q.get('name') and p['version'] == query.get('version'))

    def path_to(i):
        path = []
        while i is not None:
            path.append(i)
            i = previous[i]
        return list(reversed(path))

    result = []
    for hit in hits:
        ids = sorted(i for i in previous if matches(packages[i], hit['query']))
        if not ids:
            raise ValueError('Advisory has no reachable resolved package')
        result.append({**hit, 'packages': [
            {'package_id': i, 'shortest_path': path_to(i), 'direct_parents': parents[i]} for i in ids]})
    return result
