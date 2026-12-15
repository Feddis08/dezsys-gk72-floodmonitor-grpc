#!/usr/bin/env bash
# Regenerates the Python stubs from src/main/proto/flood_monitor.proto.
# Usage: client/generate_protos.sh [path/to/python]
set -euo pipefail
cd "$(dirname "$0")/.."
PY="${1:-${PYTHON:-.venv-client/bin/python}}"
mkdir -p client/generated
"$PY" -m grpc_tools.protoc \
  -I src/main/proto \
  --python_out=client/generated \
  --grpc_python_out=client/generated \
  src/main/proto/flood_monitor.proto
echo "Generated Python stubs in client/generated"
