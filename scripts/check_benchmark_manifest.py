"""Fail closed if the merged benchmark manifest is not isolated as intended."""
import argparse
import sys
import xml.etree.ElementTree as ET

ANDROID = '{http://schemas.android.com/apk/res/android}'


class ManifestError(Exception):
    pass


def require(condition, message):
    if not condition:
        raise ManifestError(message)


def validate(root):
    require(root.tag == 'manifest' and root.get('package') == 'myicsee.app.benchmark',
            'Unexpected benchmark package')
    for child in root:
        if child.tag.startswith('uses-permission'):
            require(child.get(ANDROID + 'name') != 'android.permission.INTERNET',
                    'Benchmark must not have INTERNET permission')
    apps = root.findall('application')
    require(len(apps) == 1, 'Expected one application')
    app = apps[0]
    require(app.get(ANDROID + 'debuggable', 'false') == 'false', 'Benchmark must not be debuggable')
    require(app.get(ANDROID + 'allowBackup') == 'false', 'Benchmark must not allow backup')
    profiles = app.findall('profileable')
    require(len(profiles) == 1 and profiles[0].get(ANDROID + 'shell') == 'true',
            'Benchmark must be shell profileable')
    for service in app.findall('service'):
        require(service.get(ANDROID + 'name', '').split('.')[-1] != 'CameraObservationService',
                'Benchmark must not include camera observation service')
    for component in list(app.findall('activity')) + list(app.findall('activity-alias')):
        name = component.get(ANDROID + 'targetActivity') or component.get(ANDROID + 'name', '')
        if name.split('.')[-1] == 'HevcDiagnosticActivity':
            require(component.get(ANDROID + 'exported') == 'false', 'Diagnostic must remain internal')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('manifest')
    args = parser.parse_args()
    try:
        validate(ET.parse(args.manifest).getroot())
    except (OSError, ET.ParseError, ManifestError) as error:
        print(str(error) if isinstance(error, ManifestError) else 'Cannot read merged manifest', file=sys.stderr)
        return 1
    print('Benchmark manifest isolation checks passed')
    return 0


if __name__ == '__main__':
    sys.exit(main())
