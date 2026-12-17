#!/usr/bin/env bash
set -euo pipefail
exec python3 "$(dirname "$0")/local-dev/check_web_seed.py" "$@"
