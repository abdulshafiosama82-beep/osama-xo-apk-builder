#!/bin/bash
set -euo pipefail
APK=$(ls out/*.apk | head -1)
BASE=$(basename "$APK")
ID=$(cat build_id.txt 2>/dev/null || echo "$GITHUB_RUN_ID")
TAG="b-${ID}"
read -r PKG VER SIZE SHA <<<"$(python3 - <<'PY'
import json
r = json.load(open('build-result.json'))
print(r['packageId'], r['versionName'], r['size'], r['sha256'])
PY
)"
gh release create "$TAG" "$APK" \
  --repo "$GITHUB_REPOSITORY" \
  --title "${PKG} ${VER}" \
  --notes "build ${ID}
package: ${PKG}
version: ${VER}
size: ${SIZE} bytes
sha256: ${SHA}" >/dev/null
ASSET="https://github.com/${GITHUB_REPOSITORY}/releases/download/${TAG}/${BASE}"
API="https://api.github.com/repos/${GITHUB_REPOSITORY}/releases/tags/${TAG}"
{
  echo "## APK جاهز"
  echo ""
  echo "- package: \`${PKG}\`"
  echo "- version: \`${VER}\`"
  echo "- size: ${SIZE} bytes"
  echo "- sha256: \`${SHA}\`"
  echo "- release tag: \`${TAG}\`"
  echo "- asset: ${ASSET}"
  echo "- release api: ${API}"
} > summary.md
cat summary.md
