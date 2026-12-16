import unittest
from dependency_routes import dependency_routes

REG = 'registry+https://github.com/rust-lang/crates.io-index'
GIT = 'git+https://github.com/example/project#' + 'a' * 40


def fixture():
    packages = [dict(id=i, name=n, version=v, source=s) for i,n,v,s in [
        ('root','lab','0.1.0',None), ('a','kit','1.0.0',GIT),
        ('b','renderer','1.0.0',REG), ('c','font','2.0.0',REG),
        ('d','font','1.0.0',REG), ('e','other','1.0.0',REG)]]
    edges = {'root':['a','b'], 'a':['c','d'], 'b':['c'], 'c':['a'], 'd':[], 'e':['c']}
    return {'packages':packages,'resolve':{'root':'root','nodes':[
        {'id':i,'dependencies':deps} for i,deps in edges.items()]}}


class RoutesTest(unittest.TestCase):
    def test_exact_version_multiple_parents_cycle(self):
        result = dependency_routes(fixture(), [{'query':{'package':{'ecosystem':'crates.io','name':'font'},'version':'2.0.0'},'ids':['RUSTSEC-test']}])
        route = result[0]['packages'][0]
        self.assertEqual(route['package_id'],'c')
        self.assertEqual(route['shortest_path'], ['root','a','c'])
        self.assertEqual(route['direct_parents'], ['a','b'])
        self.assertEqual(result[0]['ids'], ['RUSTSEC-test'])

    def test_git_commit(self):
        result = dependency_routes(fixture(), [{'query':{'commit':'a'*40},'ids':['OSV-test']}])
        self.assertEqual(result[0]['packages'][0]['shortest_path'], ['root','a'])

    def test_unknown_and_unreachable_fail(self):
        for name in ['absent','other']:
            with self.subTest(name=name), self.assertRaises(ValueError):
                dependency_routes(fixture(), [{'query':{'package':{'ecosystem':'crates.io','name':name},'version':'1.0.0'},'ids':['test']}])
        data = fixture()
        data['resolve']['nodes'][0]['dependencies'].append('missing')
        with self.assertRaises(ValueError):
            dependency_routes(data, [])

    def test_empty_findings(self):
        self.assertEqual(dependency_routes(fixture(), []), [])

if __name__ == '__main__':
    unittest.main()
