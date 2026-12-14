import unittest
import xml.etree.ElementTree as ET
from check_benchmark_manifest import validate, ManifestError

BASE = '''<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="myicsee.app.benchmark">
<application android:allowBackup="false" android:debuggable="false">
<profileable android:shell="true"/>
<activity android:name="myicsee.app.MainActivity" android:exported="true"/>
<activity android:name="myicsee.app.camera.HevcDiagnosticActivity" android:exported="false"/>
</application></manifest>'''


class BenchmarkManifestTest(unittest.TestCase):
    def test_isolated_variant(self):
        validate(ET.fromstring(BASE))

    def test_wrong_package(self):
        with self.assertRaises(ManifestError):
            validate(ET.fromstring(BASE.replace('myicsee.app.benchmark', 'myicsee.app')))

    def test_internet_in_any_permission_element(self):
        for tag in ('uses-permission', 'uses-permission-sdk-23', 'uses-permission-sdk-m'):
            with self.subTest(tag=tag), self.assertRaises(ManifestError):
                validate(ET.fromstring(BASE.replace('<application', '<' + tag + ' android:name="android.permission.INTERNET"/><application')))

    def test_observation_service(self):
        for name in ('myicsee.app.camera.CameraObservationService', '.camera.CameraObservationService'):
            with self.subTest(name=name), self.assertRaises(ManifestError):
                validate(ET.fromstring(BASE.replace('</application>', '<service android:name="' + name + '"/></application>')))

    def test_debuggable_backup_profileable(self):
        for bad in (BASE.replace('debuggable="false"', 'debuggable="true"'), BASE.replace('allowBackup="false"', 'allowBackup="true"'), BASE.replace('shell="true"', 'shell="false"')):
            with self.assertRaises(ManifestError):
                validate(ET.fromstring(bad))

    def test_exported_diagnostic(self):
        with self.assertRaises(ManifestError):
            validate(ET.fromstring(BASE.replace('HevcDiagnosticActivity" android:exported="false"', 'HevcDiagnosticActivity" android:exported="true"')))


if __name__ == '__main__':
    unittest.main()
