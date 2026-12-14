import unittest
from license_inventory import inspect_pom, make_report, pom_filename

COORD = 'g:a:1'
POM = '''<project xmlns="http://maven.apache.org/POM/4.0.0"><modelVersion>4.0.0</modelVersion><groupId>g</groupId><artifactId>a</artifactId><version>1</version>{}</project>'''
APACHE = '<licenses><license><name>Apache License, Version 2.0</name><url>https://www.apache.org/licenses/LICENSE-2.0.txt</url></license></licenses>'

class LicenseInventoryTest(unittest.TestCase):
    def test_explicit_declaration(self):
        result = inspect_pom(COORD, POM.format(APACHE).encode())
        self.assertEqual(result['status'], 'declared_candidate')
        self.assertEqual(result['declarations'][0]['spdx_candidate'], 'Apache-2.0')
    def test_missing_and_inherited(self):
        self.assertEqual(inspect_pom(COORD, None)['status'], 'missing_pom')
        self.assertEqual(inspect_pom(COORD, POM.format('').encode())['status'], 'no_direct_license')
    def test_coordinate_mismatch(self):
        self.assertEqual(inspect_pom('g:b:1', POM.format(APACHE).encode())['status'], 'coordinate_unverified')
    def test_parent_identity_not_parent_license(self):
        pom = b'<project><parent><groupId>g</groupId><artifactId>parent</artifactId><version>1</version></parent><artifactId>a</artifactId></project>'
        self.assertEqual(inspect_pom(COORD, pom)['status'], 'no_direct_license')
    def test_unknown_conflict_multiple(self):
        for licenses in ('<licenses><license><name>Custom</name></license></licenses>', APACHE.replace('https://www.apache.org/licenses/LICENSE-2.0.txt','https://opensource.org/licenses/MIT'), APACHE.replace('</licenses>','<license><name>MIT</name></license></licenses>')):
            self.assertEqual(inspect_pom(COORD, POM.format(licenses).encode())['status'], 'review_required')
    def test_invalid_xml(self):
        for raw in (b'<bad', b'<!DOCTYPE project [<!ENTITY x "y">]><project/>', b'\x00', b'x'*(1024*1024+1)):
            self.assertEqual(inspect_pom(COORD, raw)['status'], 'invalid_pom')
    def test_report_and_filename(self):
        rows = ['g:b:1', COORD, COORD]
        report = make_report(rows, 'release', 'a'*40, lambda coord: POM.format(APACHE).encode() if coord == COORD else None)
        self.assertEqual([x['coordinate'] for x in report['components']], [COORD, 'g:b:1'])
        self.assertEqual(report['counts'], {'declared_candidate': 1, 'missing_pom': 1})
        self.assertEqual(report['status'], 'review_required')
        self.assertRegex(pom_filename(COORD), r'^[0-9a-f]{64}\.pom$')
        self.assertNotEqual(pom_filename(COORD), pom_filename('g:b:1'))
        for invalid in ([], ['g:a:1','g:a:2'], ['../x:a:1']):
            with self.assertRaises(ValueError):
                make_report(invalid, 'release', 'a'*40, lambda _: None)

if __name__ == '__main__':
    unittest.main()
