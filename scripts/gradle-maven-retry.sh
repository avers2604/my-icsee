#!/usr/bin/env bash
# Bounded retry for Maven Central rate limiting only. Never wrap OSV or inference tests.
set -euo pipefail
log=$(mktemp)
trap 'rm -f "$log"' EXIT
for attempt in 1 2 3; do
    if gradle "$@" 2>&1 | tee "$log"; then
        exit 0
    else
        status=$?
    fi
    if [[ "$attempt" == 3 ]] || ! grep -Eq "Could not (GET|HEAD) 'https://repo\.maven\.apache\.org/maven2/[^']+'\. Received status code 429 from server" "$log"; then
        exit "$status"
    fi
    delay=15
    if [[ "$attempt" == 2 ]]; then delay=45; fi
    printf 'Maven Central HTTP 429; retry %s/3 after %s seconds\n' "$((attempt+1))" "$delay" >&2
    sleep "$delay"
done
