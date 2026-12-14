import unittest
from dependency_candidates import validate_locks, validate_checksums

DEBUG = {'g:a:1', 'g:b:2'}
RELEASE = {'g:a:1'}
LOCK = 'g:a:1=debugRuntimeClasspath,releaseRuntimeClasspath\ng:b:2=debugRuntimeClasspath\nempty=\n'
XML = '''<verification-metadata xmlns="https://schema.gradle.org/dependency-verification"><configuration><verify-metadata>true</verify-metadata><verify-signatures>false</verify-signatures></configuration><components><component group="g" name="a" version="1"><artifact name="a-1.jar"><sha256 value="%s"/></artifact></component></components></verification-metadata>''' % ('a' * 64)

class CandidateTests(unittest.TestCase):
    def test_exact_locks(self):
        self.assertEqual(validate_locks(LOCK, DEBUG, RELEASE), 2)
    def test_lock_drift(self):
        for bad in (LOCK.replace('g:b:2','g:b:3'), LOCK.replace('g:b:2=debugRuntimeClasspath\n',''), LOCK.replace('g:a:1=','g:a:2='), LOCK+'g:c:1=releaseRuntimeClasspath\n'):
            with self.assertRaises(ValueError):
                validate_locks(bad, DEBUG, RELEASE)
    def test_unknown_configuration(self):
        with self.assertRaises(ValueError):
            validate_locks(LOCK.replace('g:b:2=debugRuntimeClasspath','g:b:2=other'), DEBUG, RELEASE)
    def test_sha256(self):
        self.assertEqual(validate_checksums(XML.encode()), (1,1))
    def test_bad_checksum_or_bypass(self):
        for bad in (XML.replace('a'*64, '0'), XML.replace('<verify-metadata>true','<verify-metadata>false'), XML.replace('<components>', '<components>').replace('</configuration>', '<trusted-artifacts><trust group="g"/></trusted-artifacts></configuration>'), XML.replace('<sha256 ', '<sha1 '), XML.replace('</artifact>', '<sha256 value="'+'b'*64+'"/></artifact>')):
            with self.assertRaises(ValueError):
                validate_checksums(bad.encode())
    def test_doctype(self):
        with self.assertRaises(ValueError):
            validate_checksums(('<!DOCTYPE verification-metadata>'+XML).encode())

if __name__ == '__main__':
    unittest.main()
