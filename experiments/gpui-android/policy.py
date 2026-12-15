"""Source manifest gate for the isolated, permission-free GPUI lab."""
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

NS = '{http://schemas.android.com/apk/res/android}'

def require(condition, reason):
    if not condition:
        raise ValueError(reason)

def check_manifest(source):
    require(len(source) <= 16384, 'Manifest too large')
    root = ET.fromstring(source)
    require(root.tag == 'manifest' and all(c.tag == 'application' for c in root), 'Unexpected manifest declarations')
    require(len(root) == 1, 'Expected one application')
    app = root[0]
    require(app.get(NS+'allowBackup') == 'false' and app.get(NS+'usesCleartextTraffic') == 'false', 'Unsafe application policy')
    require(len(app) == 1 and app[0].tag == 'activity', 'Unexpected component')
    activity = app[0]
    require(activity.get(NS+'name') == '.LabActivity' and activity.get(NS+'exported') == 'true', 'Unexpected activity')
    require(sorted(c.tag for c in activity) == ['intent-filter','meta-data'], 'Unexpected activity declaration')
    meta = activity.find('meta-data')
    require(meta.get(NS+'name') == 'android.app.lib_name' and meta.get(NS+'value') == 'myicsee_gpui_lab', 'Wrong native library')
    intent = activity.find('intent-filter')
    require(sorted((c.tag,c.get(NS+'name')) for c in intent) == [('action','android.intent.action.MAIN'),('category','android.intent.category.LAUNCHER')], 'Only launcher entry allowed')

if __name__ == '__main__':
    check_manifest(Path(sys.argv[1]).read_text(encoding='utf-8'))
    print('GPUI lab source manifest policy passed')
