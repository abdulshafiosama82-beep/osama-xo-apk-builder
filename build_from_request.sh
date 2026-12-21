#!/bin/bash
# One command: builder request URL -> signed APK.
#   ./build_from_request.sh https://bani-ai-api.abdulshafiosama82.workers.dev/p/bani-app-XXXX
set -euo pipefail
URL="${1:?usage: build_from_request.sh <request-url>}"
TMP=$(mktemp -d)
# gateway redirects to the app subdomain; follow it, keep the final page
curl -sSL -o "$TMP/app.html" "$URL"
python3 - "$TMP" <<'PY'
import re, base64, json, sys, os
tmp = sys.argv[1]
h = open(os.path.join(tmp, 'app.html'), encoding='utf-8', errors='replace').read()
m = re.search(r'<pre[^>]*id="payload"[^>]*>(.*?)</pre>', h, re.S)
if not m:
    # gateway page: pull its redirect target and fetch that instead
    t = re.search(r'var t="([^"]+)"', h)
    if not t:
        sys.exit('no payload and no redirect target in page')
    import subprocess
    h2 = subprocess.run(['curl','-sSL','-A','Mozilla/5.0','-H','Accept: text/html',t.group(1)],
                        capture_output=True, text=True, timeout=60).stdout
    m = re.search(r'<pre[^>]*id="payload"[^>]*>(.*?)</pre>', h2, re.S)
    if not m:
        sys.exit('payload not found on ' + t.group(1))
data = json.loads(base64.b64decode(m.group(1).strip()))
json.dump(data, open(os.path.join(tmp, 'payload.json'), 'w', encoding='utf-8'), ensure_ascii=False)
print('payload:', data.get('name'), data.get('packageId'), data.get('modules'))
PY
python3 /workspace/apk-pipeline/make_apk.py --config "$TMP/payload.json"
