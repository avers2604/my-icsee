"""Regression guard for the screenshot policy of the Android client."""
from pathlib import Path
import re
import unittest


class AndroidCaptureTest(unittest.TestCase):
    def test_no_capture_blocks_in_client(self):
        src = Path(__file__).resolve().parents[1] / "app" / "src"
        block = re.compile(
            r"\bFLAG_SECURE\b|\.setSecure\s*\(\s*true\s*\)|"
            r"SecureFlagPolicy\.SecureOn|setScreenCaptureDisabled\s*\("
        )
        files = [p for name in ("main", "preview", "debug", "release")
                 for p in (src / name).rglob("*") if p.suffix in (".java", ".kt", ".xml")]
        self.assertTrue(any(p.name == "CameraPreviewActivity.java" for p in files))
        self.assertEqual([], [str(p.relative_to(src)) for p in files if block.search(p.read_text(encoding="utf-8"))])


if __name__ == "__main__":
    unittest.main()
