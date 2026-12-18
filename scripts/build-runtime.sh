#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
exec "$ROOT/third_party/dsh-go/runtime/build-runtime.sh" "${1:-arm64-v8a}"
