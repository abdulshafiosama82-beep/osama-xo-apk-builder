#!/usr/bin/env python3
"""Turn any of the three trigger shapes into ./payload.json (+ ./build_id)."""
import base64, json, os, re, subprocess, sys, urllib.request


def fetch(url):
    r = subprocess.run(['curl', '-sSL', '-A', 'Mozilla/5.0', url], capture_output=True, text=True, timeout=60)
    return r.stdout


def extract(html):
    m = re.search(r'<pre[^>]*id="payload"[^>]*>(.*?)</pre>', html, re.S)
    if m:
        return json.loads(base64.b64decode(m.group(1).strip()))
    t = re.search(r'var t="([^"]+)"', html)  # gateway page: follow its redirect target
    if t:
        return extract(fetch(t.group(1)))
    raise SystemExit('payload not found in page')


def main():
    client = os.environ.get('CLIENT_PAYLOAD') or ''
    payload = None
    build_id = os.environ.get('INPUT_ID') or ''
    if client and client.strip() not in ('', 'null', '{}'):
        data = json.loads(client)
        build_id = data.get('id') or data.get('build_id') or build_id
        if isinstance(data.get('payload'), dict):
            payload = data['payload']
        elif data.get('payload_url'):
            payload = extract(fetch(data['payload_url']))
        elif data.get('packageId') and data.get('html'):
            payload = data
    if payload is None and os.environ.get('INPUT_JSON'):
        payload = json.loads(os.environ['INPUT_JSON'])
    if payload is None and os.environ.get('INPUT_URL'):
        payload = extract(fetch(os.environ['INPUT_URL']))
    if payload is None:
        raise SystemExit('no payload given: use client_payload.payload, client_payload.payload_url, '
                         'workflow input payload_json or payload_url')
    if not payload.get('packageId') or not payload.get('html'):
        raise SystemExit('payload is missing packageId or html')
    json.dump(payload, open('payload.json', 'w', encoding='utf-8'), ensure_ascii=False)
    if not build_id:
        build_id = os.environ.get('GITHUB_RUN_ID', 'local')
    open('build_id.txt', 'w').write(build_id)
    print('payload:', payload.get('name'), payload.get('packageId'), payload.get('modules'), 'build_id', build_id)


if __name__ == '__main__':
    main()
