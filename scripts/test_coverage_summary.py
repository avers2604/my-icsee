import unittest
from coverage_summary import summarize

REPORT = b'''<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE report PUBLIC "-//JACOCO//DTD Report 1.1//EN" "report.dtd">
<report name="core"><package name="test"><counter type="LINE" missed="99" covered="1"/></package><counter type="INSTRUCTION" missed="2" covered="8"/><counter type="BRANCH" missed="1" covered="3"/><counter type="LINE" missed="1" covered="9"/></report>'''

class SummaryTest(unittest.TestCase):
    def test_aggregate_only(self):
        rows = summarize(REPORT)
        self.assertEqual(rows['LINE'], {'covered': 9, 'missed': 1, 'percent': 90.0})
        self.assertEqual(rows['BRANCH']['percent'], 75.0)
        self.assertEqual(rows['INSTRUCTION']['percent'], 80.0)
    def test_missing_and_duplicate(self):
        for raw in (REPORT.replace(b'type="BRANCH"', b'type="OTHER"'), REPORT.replace(b'</report>', b'<counter type="LINE" missed="0" covered="1"/></report>')):
            with self.assertRaises(ValueError):
                summarize(raw)
    def test_invalid_counters(self):
        for raw in (REPORT.replace(b'missed="2"', b'missed="-2"'), REPORT.replace(b'covered="8"', b'covered="x"'), REPORT.replace(b'missed="2" covered="8"', b'missed="0" covered="0"')):
            with self.assertRaises(ValueError):
                summarize(raw)
    def test_malformed_and_unsafe(self):
        for raw in (b'<report', b'<!DOCTYPE report [<!ENTITY x "a">]><report/>', b'\x00', b'<other/>'):
            with self.assertRaises(ValueError):
                summarize(raw)
    def test_oversize(self):
        with self.assertRaises(ValueError):
            summarize(b'x'*(32*1024*1024+1))

if __name__ == '__main__':
    unittest.main()
