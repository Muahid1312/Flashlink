#!/usr/bin/env bash
# Retry only recognized dependency-resolution failures; never bypass failed tests.
set -uo pipefail
if (( $# == 0 )); then exit 2; fi
log=$(mktemp)
trap 'rm -f "$log"' EXIT
for attempt in 1 2 3; do
  "$@" 2>&1 | tee "$log"
  rc=${PIPESTATUS[0]}
  if (( rc == 0 )); then exit 0; fi
  if (( attempt == 3 )); then exit "$rc"; fi
  if ! grep -Eqi 'Could not (resolve all (files|artifacts)|download|GET|get resource|find org\.jetbrains\.kotlin)|429 Too Many Requests|status code 429|502 Bad Gateway|503 Service Unavailable' "$log"; then
    exit "$rc"
  fi
  if grep -Eqi '([0-9]+ tests completed, [1-9][0-9]* failed|AssertionError|There were failing tests)' "$log"; then exit "$rc"; fi
  echo "Dependency resolution failed (attempt $attempt/3); retrying in $((attempt * 30)) seconds." >&2
  sleep "$((attempt * 30))"
done
exit 1
