#!/usr/bin/env bash
set -euo pipefail

for tool in python3 ruby jq; do
  if ! command -v "$tool" >/dev/null 2>&1; then
    echo "Infrastructure verification requires '$tool' in PATH; see README.md (backend verification requirements)." >&2
    exit 1
  fi
done

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
export PYTHONDONTWRITEBYTECODE=1
exec python3 -m unittest discover -s "$root/e2e/tests"
