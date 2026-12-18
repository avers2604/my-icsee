"""Run the permissionless synthetic ONNX smoke on one disposable API30 emulator."""
import argparse
import os
import re
from pathlib import Path
import subprocess
import time

SERIAL = 'emulator-5554'
REQUIRED = (
    'INSTRUMENTATION_RESULT: smoke=PASS',
    'INSTRUMENTATION_RESULT: permissions=NONE',
    'INSTRUMENTATION_RESULT: components=NONE',
    'INSTRUMENTATION_RESULT: telemetry=DISABLED',
    'INSTRUMENTATION_RESULT: runtime=1.32.0',
    'INSTRUMENTATION_RESULT: cases=6',
    'INSTRUMENTATION_CODE: -1',
)


def wait_for_boot(poll, read_boot, timeout_s=360, clock=time.monotonic, pause=time.sleep):
    deadline = clock() + timeout_s
    while clock() < deadline:
        status = poll()
        if status is not None:
            raise RuntimeError(f'Emulator exited before boot: {status}')
        ready = read_boot()
        status = poll()
        if status is not None:
            raise RuntimeError(f'Emulator exited before boot: {status}')
        if ready and clock() < deadline:
            return
        remaining = deadline - clock()
        if remaining > 0:
            pause(min(3, remaining))
    raise TimeoutError('Android emulator boot deadline exceeded')


def verify_report(report, detector=False, decoder=False):
    if decoder and not detector:
        raise ValueError('Decoder probe requires detector')
    lines = [line for line in report.splitlines()
             if line.startswith(('INSTRUMENTATION_RESULT:', 'INSTRUMENTATION_CODE:'))]
    expected = list(REQUIRED)
    if detector:
        expected.append('INSTRUMENTATION_RESULT: detector=PASS')
        expected.extend('INSTRUMENTATION_RESULT: ' + case + '=100,0,0'
                        for case in ('blank', 'gradient'))
        prefix = 'INSTRUMENTATION_RESULT: positive='
        matches = [line for line in lines if line.startswith(prefix)]
        if len(matches) != 1:
            raise ValueError('Missing or duplicate positive fixture')
        match = re.fullmatch(r'100,([0-9]{1,2}),0,([0-9]{1,2}),([0-9]{1,4})', matches[0][len(prefix):])
        if not match:
            raise ValueError('Invalid positive fixture')
        count, matched, score = map(int, match.groups())
        if not 1 <= matched <= count <= 64 or not 750 <= score <= 1000:
            raise ValueError('Positive fixture outside acceptance limits')
        expected.append(matches[0])
    if decoder:
        expected.append('INSTRUMENTATION_RESULT: overlay=PASS')
        prefix = 'INSTRUMENTATION_RESULT: decoder='
        matches = [line for line in lines if line.startswith(prefix)]
        if len(matches) != 1:
            raise ValueError('Missing or duplicate decoder result')
        match = re.fullmatch(r'3,3,([0-9]{1,5}),([0-9]{1,5})', matches[0][len(prefix):])
        if not match:
            raise ValueError('Invalid decoder result')
        median, maximum = map(int, match.groups())
        if not 0 <= median <= maximum <= 60000:
            raise ValueError('Invalid decoder timing')
        expected.append(matches[0])
    if sorted(lines) != sorted(expected):
        raise ValueError('Unexpected instrumentation result')


def run_smoke(apk, reports, detector=False, decoder=False):
    if decoder and not detector:
        raise ValueError('Decoder probe requires detector')
    reports.mkdir(parents=True, exist_ok=True)
    sdk = Path(os.environ['ANDROID_HOME'])
    emulator = sdk / 'emulator/emulator'
    adb = str(sdk / 'platform-tools/adb')
    device = [adb, '-s', SERIAL]
    subprocess.run([adb, 'start-server'], check=True, timeout=30)
    subprocess.run([str(emulator), '-accel-check'], check=True, timeout=30)
    subprocess.run([str(emulator), '-version'], check=True, timeout=30)
    log_path = reports / 'emulator.log'
    with log_path.open('w') as log:
        process = subprocess.Popen([str(emulator), '-avd', 'onnx-smoke', '-port', '5554',
                                    '-no-window', '-no-audio', '-no-snapshot', '-gpu', 'swiftshader',
                                    '-accel', 'on', '-camera-back', 'none', '-camera-front', 'none'],
                                   stdin=subprocess.DEVNULL, stdout=log, stderr=subprocess.STDOUT)
        try:
            def read_boot():
                try:
                    result = subprocess.run(device + ['shell', 'getprop', 'sys.boot_completed'],
                                            capture_output=True, text=True, timeout=5)
                    return result.returncode == 0 and result.stdout.strip() == '1'
                except subprocess.TimeoutExpired:
                    return False

            wait_for_boot(process.poll, read_boot)
            api = subprocess.check_output(device + ['shell', 'getprop', 'ro.build.version.sdk'],
                                          text=True, timeout=10).strip()
            if api != '30':
                raise RuntimeError('Unexpected emulator API')
            subprocess.run(device + ['install', str(apk)], check=True, timeout=90)
            report = reports / ('detector-smoke.txt' if detector else 'synthetic-smoke.txt')
            with report.open('w') as output:
                subprocess.run(device + ['shell', 'am', 'instrument', '-w', '-r',
                                          '-e', 'detector', 'true' if detector else 'false',
                                          '-e', 'decoder', 'true' if decoder else 'false',
                                          'myicsee.onnxreview/myicsee.onnxreview.SmokeInstrumentation'],
                               stdout=output, stderr=subprocess.STDOUT, check=True, timeout=240 if detector else 90)
            result = report.read_text()
            print(result, end='')
            verify_report(result, detector, decoder)
        finally:
            if process.poll() is None:
                process.terminate()
                try:
                    process.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait(timeout=10)
            with log_path.open('rb') as diagnostics:
                diagnostics.seek(max(0, log_path.stat().st_size - 16384))
                print(diagnostics.read().decode('utf-8', errors='replace'), flush=True)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('apk', type=Path)
    parser.add_argument('reports', type=Path)
    parser.add_argument('--detector', action='store_true')
    parser.add_argument('--decoder', action='store_true')
    args = parser.parse_args()
    run_smoke(args.apk, args.reports, args.detector, args.decoder)


if __name__ == '__main__':
    main()
