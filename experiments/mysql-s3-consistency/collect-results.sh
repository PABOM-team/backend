#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
run=${1:-$(ls -1t results | head -1)}
[[ "$run" =~ ^[0-9]{8}-[0-9]{6}-[0-9a-f]{8}$ && -f "results/$run/metadata.json" ]] || exit 1
python3 report.py "results/$run"
cat "results/$run/summary.md"
