#!/usr/bin/env bash
# Fetches Morpheus URLs with a browser session (tools/fetch.py).
#   ENV_FILE=~/.config/vm-tuneup-lab/admin.env MORPHEUS_URL=https://<manager> PATHS=$'/path1\n/path2' tools/fetch.sh [out-dir]
set -euo pipefail
cd "$(dirname "$0")/.."
OUTDIR="${1:-spike/raw/fetch}"; mkdir -p "$OUTDIR"
set -a; . "${ENV_FILE:?set ENV_FILE}"; set +a
docker run --rm --network host -u "$(id -u):$(id -g)" -e HOME=/tmp -e MORPHEUS_URL -e PATHS -e METHOD \
  -e MORPHEUS_USER="$LAB_MORPHEUS_USER" -e MORPHEUS_PASSWORD="$LAB_MORPHEUS_PASSWORD" -e OUT_DIR=/out \
  -v "$PWD/tools":/tools:ro -v "$PWD/$OUTDIR":/out "${UI_IMAGE:-vme-insight-shots:latest}" python3 /tools/fetch.py
