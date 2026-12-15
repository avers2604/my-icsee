import unittest
from policy import check_manifest

VALID = '''<manifest xmlns:android="http://schemas.android.com/apk/res/android">
<application android:allowBackup="false" android:usesCleartextTraffic="false">
<activity android:name=".LabActivity" android:exported="true">
<meta-data android:name="android.app.lib_name" android:value="myicsee_gpui_lab"/>
<intent-filter><action android:name="android.intent.action.MAIN"/><category android:name="android.intent.category.LAUNCHER"/></intent-filter>
</activity></application></manifest>'''

class ManifestPolicyTest(unittest.TestCase):
    def test_minimal_launcher(self):
        check_manifest(VALID)

    def test_rejects_permissions_and_extra_components(self):
        for item in ('<uses-permission android:name="android.permission.INTERNET"/>', '<uses-permission-sdk-23 android:name="android.permission.RECORD_AUDIO"/>'):
            with self.assertRaises(ValueError):
                check_manifest(VALID.replace('<application', item+'<application'))
        for item in ('<service android:name=".S"/>', '<provider android:name=".P"/>', '<receiver android:name=".R"/>'):
            with self.assertRaises(ValueError):
                check_manifest(VALID.replace('</application>', item+'</application>'))

    def test_rejects_backup_deeplink_and_wrong_library(self):
        for text in (VALID.replace('allowBackup="false"','allowBackup="true"'), VALID.replace('usesCleartextTraffic="false"','usesCleartextTraffic="true"'), VALID.replace('android.intent.action.MAIN','android.intent.action.VIEW'), VALID.replace('myicsee_gpui_lab','other')):
            with self.assertRaises(ValueError):
                check_manifest(text)

if __name__ == '__main__':
    unittest.main()
