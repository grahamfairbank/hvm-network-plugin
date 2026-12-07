#!/usr/bin/env bash
# Uploads dist/hvm-network-plugin-<version>.jar to a Morpheus appliance (install or upgrade in place).
#   ENV_FILE=~/.config/vm-tuneup-lab/admin.env MORPHEUS_URL=https://<manager> [CA_CERT=<pem>] tools/deploy-lab.sh
# ENV_FILE defines LAB_MORPHEUS_USER and LAB_MORPHEUS_PASSWORD; a fresh API token is requested each run.
set -euo pipefail
cd "$(dirname "$0")/.."
set -a; . "${ENV_FILE:?set ENV_FILE}"; set +a
URL="${MORPHEUS_URL:?set MORPHEUS_URL}"
CA=(); [ -n "${CA_CERT:-}" ] && CA=(--cacert "$CA_CERT")
version=$(grep -E '^version=' gradle.properties | cut -d= -f2)
jar="dist/hvm-network-plugin-${version}.jar"
[ -f "$jar" ] || { echo "no $jar: run tools/build.sh first"; exit 1; }
tok=$(curl -fsS "${CA[@]}" -m 20 -X POST "$URL/oauth/token?grant_type=password&scope=write&client_id=morph-api" \
  --data-urlencode "username=$LAB_MORPHEUS_USER" --data-urlencode "password=$LAB_MORPHEUS_PASSWORD" \
  | python3 -c 'import json,sys; print(json.load(sys.stdin)["access_token"])')
curl -fsS "${CA[@]}" -m 180 -H "Authorization: Bearer $tok" -F "file=@$jar" "$URL/api/plugins/upload" \
  | python3 -c 'import json,sys; p=json.load(sys.stdin).get("plugin") or {}; print("uploaded:", p.get("id"), p.get("code"), p.get("version"), p.get("status"), p.get("statusMessage") or "")'
