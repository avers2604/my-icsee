import os
from pathlib import Path
import subprocess
import tempfile
import unittest

SCRIPT = Path(__file__).with_name('gradle-maven-retry.sh')


class RetryTest(unittest.TestCase):
    def run_case(self, failures, expected_status, expected_calls, expected_sleeps):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / 'gradle').write_text('''#!/bin/bash
set -eu
n=0
if [ -f "$CASE_ROOT/count" ]; then n=$(cat "$CASE_ROOT/count"); fi
n=$((n+1))
echo "$n" > "$CASE_ROOT/count"
if [ "$#" -ne 2 ] || [ "$1" != --no-daemon ] || [ "$2" != "task name" ]; then exit 99; fi
file="$CASE_ROOT/failure-$n"
if [ -f "$file" ]; then cat "$file"; exit 17; fi
exit 0
''')
            (root / 'sleep').write_text('''#!/bin/bash
printf '%s\n' "$1" >> "$CASE_ROOT/sleeps"
''')
            for name in ('gradle', 'sleep'):
                (root / name).chmod(0o700)
            for i, failure in enumerate(failures, 1):
                (root / f'failure-{i}').write_text(failure + '\n')
            env = dict(os.environ, PATH=str(root) + os.pathsep + os.environ['PATH'], CASE_ROOT=str(root))
            result = subprocess.run(['bash', str(SCRIPT), '--no-daemon', 'task name'],
                                    env=env, text=True, capture_output=True, timeout=5)
            self.assertEqual(result.returncode, expected_status, result.stdout + result.stderr)
            self.assertEqual(int((root / 'count').read_text()), expected_calls)
            sleeps = root / 'sleeps'
            self.assertEqual(sleeps.read_text().splitlines() if sleeps.exists() else [], expected_sleeps)

    def test_success_and_retry(self):
        rate_limit = "Could not GET 'https://repo.maven.apache.org/maven2/x/x.pom'. Received status code 429 from server: Too Many Requests"
        self.run_case([], 0, 1, [])
        self.run_case([rate_limit], 0, 2, ['15'])
        self.run_case([rate_limit, rate_limit], 0, 3, ['15', '45'])
        self.run_case([rate_limit] * 3, 17, 3, ['15', '45'])

    def test_non_maven_failures_not_retried(self):
        for failure in ('Compilation failed', 'OSV checked 3 resolved Maven coordinates; 1 advisory matches.',
                        "Could not GET 'https://example.org/x'. Received status code 429 from server",
                        "Could not GET 'https://repo.maven.apache.org/maven2/x'. Received status code 404 from server"):
            with self.subTest(failure=failure):
                self.run_case([failure], 17, 1, [])


if __name__ == '__main__':
    unittest.main()
