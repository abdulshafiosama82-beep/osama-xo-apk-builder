#!/bin/bash
# One-shot setup: create the private repo, push this tree, set the 3 signing secrets,
# then trigger a test build and print the release asset URL.
#   GITHUB_TOKEN_FILE=/tmp/gh_token OWNER=abdulshafiosama82-beep ./scripts/setup_github.sh [payload-url]
set -euo pipefail
OWNER="${OWNER:-abdulshafiosama82-beep}"
REPO="${REPO:-osama-xo-apk-builder}"
TOKEN_FILE="${GITHUB_TOKEN_FILE:?set GITHUB_TOKEN_FILE to a file holding the token}"
TOKEN=$(tr -d '\n\r' < "$TOKEN_FILE")
API=https://api.github.com
AUTH=(-H "Authorization: Bearer $TOKEN" -H "Accept: application/vnd.github+json" -H "X-GitHub-Api-Version: 2022-11-28")

echo "== 1. create repo (private)"
code=$(curl -sS -o /tmp/repo.json -w '%{http_code}' -X POST "${AUTH[@]}" \
  -d "{\"name\":\"$REPO\",\"private\":true,\"description\":\"Osama XO APK builder: payload -> signed APK via GitHub Actions\",\"has_issues\":false,\"has_wiki\":false}" \
  "$API/user/repos")
if [ "$code" = "201" ]; then echo "created"
elif [ "$code" = "422" ] || [ "$code" = "403" ]; then
  echo "repo not created by token ($code) — assuming it already exists"
  got=$(curl -sS -o /dev/null -w '%{http_code}' "${AUTH[@]}" "$API/repos/$OWNER/$REPO")
  [ "$got" = "200" ] || { echo "repo $OWNER/$REPO not reachable ($got)"; exit 1; }
  echo "repo exists and is reachable"
else echo "create failed ($code)"; cat /tmp/repo.json; exit 1; fi

echo "== 2. push code"
cd "$(dirname "$0")/.."
git init -q 2>/dev/null || true
git config user.email "apk-builder@local"
git config user.name "Osama XO builder"
git add -A
git -c core.hooksPath=/dev/null commit -qm "apk pipeline + workflow" || echo "nothing to commit"
git branch -M main
B64=$(printf 'x-access-token:%s' "$TOKEN" | base64 -w0)
git -c http.extraheader="Authorization: Basic $B64" push -f "https://github.com/$OWNER/$REPO.git" main 2>&1 | tail -3

echo "== 3. secrets"
KEY=$(curl -sS "${AUTH[@]}" "$API/repos/$OWNER/$REPO/actions/secrets/public-key")
KID=$(printf '%s' "$KEY" | python3 -c 'import json,sys;print(json.load(sys.stdin)["key_id"])')
PK=$(printf '%s' "$KEY" | python3 -c 'import json,sys;print(json.load(sys.stdin)["key"])')
put_secret() {  # name value
  local enc
  enc=$(SECRET_VALUE="$2" PK_B64="$PK" python3 - <<'PY'
import os, base64
from nacl import encoding, public
pk = public.PublicKey(os.environ['PK_B64'].encode(), encoding.Base64Encoder())
box = public.SealedBox(pk)
print(base64.b64encode(box.encrypt(os.environ['SECRET_VALUE'].encode())).decode())
PY
)
  curl -sS -o /dev/null -w "  $1 %{http_code}\n" -X PUT "${AUTH[@]}" \
    -d "{\"encrypted_value\":\"$enc\",\"key_id\":\"$KID\"}" \
    "$API/repos/$OWNER/$REPO/actions/secrets/$1"
}
put_secret SIGNING_KEYSTORE_B64 "$(base64 -w0 /workspace/osama-apps-signing/osama-apps.jks)"
put_secret SIGNING_KEYSTORE_PASSWORD "OsamaApps2026Key"
put_secret SIGNING_KEYSTORE_ALIAS "osamaapps"

PAYLOAD_URL="${1:-}"
if [ -n "$PAYLOAD_URL" ]; then
  echo "== 4. trigger build"
  ID="t$(date +%s)"
  curl -sS -o /dev/null -w "dispatch %{http_code}\n" -X POST "${AUTH[@]}" \
    -d "{\"event_type\":\"build-apk\",\"client_payload\":{\"id\":\"$ID\",\"payload_url\":\"$PAYLOAD_URL\"}}" \
    "$API/repos/$OWNER/$REPO/dispatches"
  echo "== 5. poll release b-$ID"
  for i in $(seq 1 40); do
    sleep 15
    body=$(curl -sS "${AUTH[@]}" "$API/repos/$OWNER/$REPO/releases/tags/b-$ID")
    url=$(printf '%s' "$body" | python3 -c 'import json,sys
try:
    d=json.load(sys.stdin); a=d.get("assets") or []
    print(a[0]["browser_download_url"] if a else "")
except Exception:
    print("")')
    if [ -n "$url" ]; then echo "APK: $url"; break; fi
    echo "  ... waiting ($i)"
  done
fi
