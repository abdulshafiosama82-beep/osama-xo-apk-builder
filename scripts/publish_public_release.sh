#!/bin/bash
# Publish an APK to the public releases-only repo and print its direct download URL.
#   GITHUB_TOKEN_FILE=... ./scripts/publish_public_release.sh <tag> <apk> [title] [notes]
set -euo pipefail
TAG="${1:?tag}"; APK="${2:?apk path}"; TITLE="${3:-$TAG}"; NOTES="${4:-signed APK}"
PUBLIC_REPO="${PUBLIC_REPO:-abdulshafiosama82-beep/osama-xo-apk-releases}"
TOKEN_FILE="${GITHUB_TOKEN_FILE:?set GITHUB_TOKEN_FILE}"
TOKEN=$(tr -d '\n\r' < "$TOKEN_FILE")
[ -f "$APK" ] || { echo "no such apk: $APK"; exit 1; }
NAME=$(basename "$APK")
API=https://api.github.com/repos/$PUBLIC_REPO
AUTH=(-H "Authorization: Bearer $TOKEN" -H "Accept: application/vnd.github+json" -H "X-GitHub-Api-Version: 2022-11-28")
SIZE=$(stat -c%s "$APK"); SHA=$(sha256sum "$APK" | cut -d' ' -f1)

# release (idempotent: reuse if the tag already exists)
code=$(curl -sS -o /tmp/pub_rel.json -w '%{http_code}' "${AUTH[@]}" "$API/releases/tags/$TAG")
if [ "$code" != "200" ]; then
  curl -sS -o /tmp/pub_rel.json -X POST "${AUTH[@]}" \
    -d "$(python3 -c 'import json,sys;print(json.dumps({"tag_name":sys.argv[1],"name":sys.argv[2],"body":sys.argv[3],"draft":False,"prerelease":False}))' "$TAG" "$TITLE" "$NOTES")" \
    "$API/releases" >/dev/null
fi
UP="https://uploads.github.com/repos/$PUBLIC_REPO/releases/$(python3 -c 'import json;print(json.load(open("/tmp/pub_rel.json"))["id"])')/assets?name=$NAME"
curl -sS -o /tmp/pub_asset.json -X POST "${AUTH[@]}" -H "Content-Type: application/vnd.android.package-archive" --data-binary "@$APK" "$UP" >/dev/null
URL="https://github.com/$PUBLIC_REPO/releases/download/$TAG/$NAME"
echo "tag:    $TAG"
echo "file:   $NAME"
echo "size:   $SIZE bytes"
echo "sha256: $SHA"
echo "url:    $URL"
