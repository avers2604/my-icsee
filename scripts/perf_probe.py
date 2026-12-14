#!/usr/bin/env python3
"""Local ADB measurements; print only allowlisted numbers, never raw device dumps."""
import argparse
import json
import math
import re
import statistics
import subprocess
import sys
import time

PACKAGE = 'myicsee.app'
COMPONENT = PACKAGE + '/.MainActivity'


class ProbeError(Exception):
    pass


def unique(pattern, text, convert=int):
    matches = re.findall(pattern, text, re.MULTILINE)
    return convert(matches[0]) if len(matches) == 1 else None


def parse_start(text):
    if unique(r'^Status:[ \t]*(\w+)[ \t]*\r?$', text, str) != 'ok':
        raise ProbeError('Startup failed')
    states = re.findall(r'^LaunchState:[ \t]*(\w+)[ \t]*\r?$', text, re.MULTILINE)
    if states and states != ['COLD']:
        raise ProbeError('Startup was not cold')
    value = unique(r'^TotalTime:[ \t]*(\d+)[ \t]*\r?$', text)
    if value is None or value <= 0:
        raise ProbeError('Startup time unavailable')
    return value


def parse_memory(text):
    modern = re.findall(r'^[ \t]*TOTAL PSS:[ \t]*(\d+)\b', text, re.MULTILINE)
    if modern:
        return int(modern[0]) if len(modern) == 1 else None
    return unique(r'^[ \t]*TOTAL[ \t]+(\d+)[ \t]+\d+[ \t]+\d+\b', text)


def parse_cpu(text, pid):
    return unique(r'^[ \t]*\+?([0-9]+(?:\.[0-9]+)?)%[ \t]+' + str(pid) + '/' + re.escape(PACKAGE) + r':[ \t]', text, float)


def parse_frames(text):
    count = unique(r'^\s*Total frames rendered:[ \t]*(\d+)[ \t]*\r?$', text)
    jank = unique(r'^\s*Janky frames:[ \t]*(\d+)\b', text)
    if count is None or jank is None or jank > count:
        return None
    return {'ui_frames': count, 'ui_janky_frames': jank,
            'ui_p50_ms': unique(r'^\s*50th percentile:[ \t]*(\d+)ms[ \t]*\r?$', text),
            'ui_p95_ms': unique(r'^\s*95th percentile:[ \t]*(\d+)ms[ \t]*\r?$', text)}


def summarize(values):
    if not values:
        return None
    ordered = sorted(values)
    return {'count': len(ordered), 'median_ms': statistics.median(ordered),
            'p95_ms': ordered[math.ceil(0.95 * len(ordered)) - 1]}


def pid_of(run):
    text = run('pidof', PACKAGE).strip()
    if not re.fullmatch(r'[1-9][0-9]{0,9}', text):
        raise ProbeError('Expected one running app process')
    return text


def collect_snapshot(run):
    pid = pid_of(run)
    memory = parse_memory(run('dumpsys', 'meminfo', pid))
    cpu = parse_cpu(run('dumpsys', 'cpuinfo'), pid)
    frames = parse_frames(run('dumpsys', 'gfxinfo', PACKAGE))
    if pid != pid_of(run):
        raise ProbeError('App process changed during measurement')
    if memory is None and cpu is None and frames is None:
        raise ProbeError('No supported measurement available')
    return {'mode': 'snapshot', 'pss_kib': memory, 'cpu_recent_percent': cpu, 'ui': frames}


def collect_startup(run, count, sleep=time.sleep):
    if not 1 <= count <= 20:
        raise ProbeError('Invalid sample count')
    values = []
    for _ in range(count):
        run('am', 'force-stop', PACKAGE)
        sleep(1)
        values.append(parse_start(run('am', 'start', '-W', '-n', COMPONENT)))
        sleep(2)
    return {'mode': 'process_cold_start', 'total_time_ms': values, 'summary': summarize(values)}


def adb_runner(serial):
    prefix = ['adb', '-s', serial] if serial else ['adb']
    def run(*args):
        try:
            result = subprocess.run(prefix + ['shell', *args], capture_output=True,
                                    text=True, errors='replace', timeout=45, check=True)
        except (OSError, subprocess.SubprocessError):
            raise ProbeError('ADB command failed; check authorized device and app state') from None
        return result.stdout
    return run


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('mode', choices=['snapshot', 'startup'])
    parser.add_argument('--serial', help='Optional authorized ADB target; not included in report')
    parser.add_argument('--runs', type=int, default=10)
    parser.add_argument('--allow-force-stop', action='store_true',
                        help='Required for startup; stops app including background observation')
    args = parser.parse_args(argv)
    if args.mode == 'startup' and not args.allow_force_stop:
        parser.error('startup requires --allow-force-stop; use a test device with observation disabled')
    try:
        run = adb_runner(args.serial)
        report = collect_snapshot(run) if args.mode == 'snapshot' else collect_startup(run, args.runs)
    except ProbeError as error:
        print(str(error), file=sys.stderr)
        return 1
    print(json.dumps(report, indent=2, allow_nan=False))
    return 0


if __name__ == '__main__':
    sys.exit(main())
