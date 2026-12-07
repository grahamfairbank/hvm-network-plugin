#!/usr/bin/env bash
# Runs tools/ui-check.py in the Playwright image against a Morpheus appliance.
#   ENV_FILE=~/.config/vm-tuneup-lab/admin.env MORPHEUS_URL=https://<manager> CLUSTER_ID=<id> [HOST_ID=<id>] [VM_ID=<id>] \
#     [ACTIONS=1] tools/ui-check.sh [out-dir]
# ACTIONS=1 also blinks a port and starts a CDP capture on the host (needs Operate).
# ENV_FILE must define LAB_MORPHEUS_USER and LAB_MORPHEUS_PASSWORD (never commit it).
set -euo pipefail
cd "$(dirname "$0")/.."
OUTDIR="${1:-spike/ui}"; mkdir -p "$OUTDIR"
set -a; . "${ENV_FILE:?set ENV_FILE}"; set +a
docker run --rm --network host -u "$(id -u):$(id -g)" -e HOME=/tmp \
  -e MORPHEUS_URL -e CLUSTER_ID -e HOST_ID -e VM_ID -e ACTIONS -e TAB -e OUT=/out \
  -e MORPHEUS_USER="$LAB_MORPHEUS_USER" -e MORPHEUS_PASSWORD="$LAB_MORPHEUS_PASSWORD" \
  -v "$PWD/tools":/tools:ro -v "$PWD/$OUTDIR":/out \
  "${UI_IMAGE:-vme-insight-shots:latest}" python3 /tools/ui-check.py
