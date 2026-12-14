import unittest
from generate_sbom import build_sbom

REV = 'a' * 40

class SbomTest(unittest.TestCase):
    def test_components_and_determinism(self):
        rows = ['z.lib:b:2', 'a.lib:a:1', 'z.lib:b:2']
        bom = build_sbom(rows, 'release', REV)
        self.assertEqual(bom, build_sbom(list(reversed(rows)), 'release', REV))
        self.assertEqual(bom['bomFormat'], 'CycloneDX')
        self.assertEqual([x['purl'] for x in bom['components']], ['pkg:maven/a.lib/a@1', 'pkg:maven/z.lib/b@2'])
        self.assertEqual(bom['compositions'][0]['aggregate'], 'incomplete')
        self.assertNotIn('dependencies', bom)
    def test_variants(self):
        for variant in ('debug', 'release', 'benchmark', 'benchmark-test'):
            bom = build_sbom(['g:a:1'], variant, REV)
            self.assertIn(variant, bom['metadata']['component']['name'])
        with self.assertRaises(ValueError):
            build_sbom(['g:a:1'], '../release', REV)
    def test_invalid_input(self):
        for rows in ([], ['g:a'], ['g:a:1\nsecret'], ['g:a:1+'], ['g:a:1', 'g:a:2']):
            # A plus is allowed in a Maven version and must be escaped in purl.
            if rows == ['g:a:1+']:
                self.assertEqual(build_sbom(rows, 'release', REV)['components'][0]['purl'], 'pkg:maven/g/a@1%2B')
            else:
                with self.assertRaises(ValueError):
                    build_sbom(rows, 'release', REV)
        with self.assertRaises(ValueError):
            build_sbom(['g:a:1'], 'release', 'not-a-commit')
    def test_test_libraries_cannot_leak(self):
        for row in ('junit:junit:4.13.2', 'androidx.benchmark:benchmark-macro-junit4:1.3.4', 'org.jetbrains.kotlinx:kotlinx-coroutines-test-jvm:1.9.0', 'androidx.test:runner:1.6.2'):
            with self.assertRaises(ValueError):
                build_sbom([row], 'release', REV)
            self.assertEqual(len(build_sbom([row], 'benchmark-test', REV)['components']), 1)
    def test_isolated_profileinstaller(self):
        row = 'androidx.profileinstaller:profileinstaller:1.4.1'
        self.assertEqual(build_sbom([row], 'benchmark', REV)['components'][0]['name'], 'profileinstaller')
    def test_no_invented_hashes(self):
        bom = build_sbom(['g:a:1'], 'debug', REV)
        self.assertNotIn('hashes', bom['components'][0])
        self.assertNotIn('licenses', bom['components'][0])

if __name__ == '__main__':
    unittest.main()
