#!/usr/bin/env python3
"""Osama XO APK pipeline: builder payload JSON -> signed WebView APK.

Usage:
  python3 make_apk.py --config payload.json [--outdir /workspace/apk-out] [--json]
"""
import argparse, base64, hashlib, json, os, re, shutil, subprocess, sys

SDK_BT = os.environ.get('SDK_BT', '/tmp/sdk/android-14')
SDK_JAR = os.environ.get('SDK_JAR', '/tmp/sdk/android-36/android.jar')
JDK_BIN = os.environ.get('JDK_BIN', '/tmp/sdk/jdk-17.0.21.1+2/bin')
KEYSTORE = os.environ.get('KEYSTORE_PATH', '/workspace/osama-apps-signing/osama-apps.jks')
KS_PASS = os.environ.get('KEYSTORE_PASSWORD', 'OsamaApps2026Key')
KS_ALIAS = os.environ.get('KEYSTORE_ALIAS', 'osamaapps')
PIPELINE = os.environ.get('PIPELINE_DIR', os.path.dirname(os.path.abspath(__file__)))
SHELL_PKG = 'com.osamaxo.shell'

MODULE_PERMS = {
    'wifi': ['ACCESS_WIFI_STATE', 'CHANGE_WIFI_STATE', 'ACCESS_NETWORK_STATE',
             'ACCESS_FINE_LOCATION', 'ACCESS_COARSE_LOCATION', 'NEARBY_WIFI_DEVICES'],
    'bluetooth': ['BLUETOOTH', 'BLUETOOTH_ADMIN', 'BLUETOOTH_SCAN', 'BLUETOOTH_CONNECT'],
    'notify': ['POST_NOTIFICATIONS'],
    'torch': ['CAMERA', 'FLASHLIGHT'],
    'vibrate': ['VIBRATE'],
    'device': ['ACCESS_NETWORK_STATE'],
}
MODULES = list(MODULE_PERMS.keys())
ICON_SIZES = {'mdpi': 48, 'hdpi': 72, 'xhdpi': 96, 'xxhdpi': 144, 'xxxhdpi': 192}


def fail(msg):
    print('ERROR: ' + msg, file=sys.stderr)
    sys.exit(2)


def sh(cmd, cwd=None):
    r = subprocess.run(cmd, shell=True, cwd=cwd, capture_output=True, text=True,
                       env=dict(os.environ, PATH=JDK_BIN + ':' + SDK_BT + ':' + os.environ.get('PATH', '')))
    if r.returncode != 0:
        fail('command failed: %s\n%s\n%s' % (cmd, r.stdout[-2000:], r.stderr[-2000:]))
    return r.stdout


def java_str(s):
    return json.dumps(s, ensure_ascii=True)


def norm_payload(cfg):
    name = (cfg.get('name') or cfg.get('appName') or 'تطبيق').strip()
    pkg = (cfg.get('packageId') or cfg.get('package') or '').strip()
    if not re.match(r'^[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z][a-zA-Z0-9_]*)+$', pkg):
        fail('package id غير صالح: %r' % pkg)
    html = cfg.get('html') or cfg.get('indexHtml') or ''
    if not html.strip():
        fail('مفيش HTML في الـpayload')
    start = cfg.get('startFile') or 'index.html'
    modules = [m for m in (cfg.get('modules') or []) if m in MODULES]
    unknown = [m for m in (cfg.get('modules') or []) if m not in MODULES]
    finish = cfg.get('finish') or {}
    splash = '#0F172A'
    try:
        splash = (finish.get('splash') or {}).get('color') or splash
    except Exception:
        pass
    perms = set()
    for m in modules:
        for x in MODULE_PERMS[m]:
            perms.add('android.permission.' + x)
    for p in (cfg.get('permissions') or []):
        p = str(p).strip()
        if not p:
            continue
        if not p.startswith('android.permission.'):
            p = 'android.permission.' + p
        perms.add(p)
    perms = sorted(perms)
    return {
        'name': name,
        'packageId': pkg,
        'versionName': str(cfg.get('versionName') or '1.0.0'),
        'versionCode': int(cfg.get('versionCode') or 1),
        'minSdk': int(cfg.get('minSdk') or 24),
        'startFile': start,
        'html': html,
        'icon': cfg.get('icon') or '',
        'modules': modules,
        'unknownModules': unknown,
        'permissions': perms,
        'splash': splash,
        'backButton': bool(finish.get('backButton', True)),
        'appName': finish.get('appName') or name,
    }


def make_icon(spec, name, splash, res_dir):
    from PIL import Image, ImageDraw
    src = None
    if spec:
        try:
            if spec.startswith('data:'):
                spec = spec.split(',', 1)[1]
            raw = base64.b64decode(spec)
            src = Image.open(__import__('io').BytesIO(raw)).convert('RGBA')
        except Exception:
            src = None
    if src is None:
        S = 4
        N = 192 * S
        img = Image.new('RGB', (1, N))
        base = splash.lstrip('#')
        r0, g0, b0 = int(base[0:2], 16), int(base[2:4], 16), int(base[4:6], 16)
        for y in range(N):
            t = y / N
            img.putpixel((0, y), (int(r0 + (16 - r0) * t), int(g0 + (24 - g0) * t), int(b0 + (32 - b0) * t)))
        img = img.resize((N, N))
        mask = Image.new('L', (N, N), 0)
        ImageDraw.Draw(mask).rounded_rectangle([0, 0, N - 1, N - 1], radius=int(N * 0.22), fill=255)
        out = Image.new('RGBA', (N, N), (0, 0, 0, 0))
        out.paste(img, (0, 0), mask)
        d = ImageDraw.Draw(out)
        d.rounded_rectangle([int(N * 0.26), int(N * 0.26), int(N * 0.74), int(N * 0.74)],
                            radius=int(N * 0.09), outline=(255, 255, 255, 235), width=int(N * 0.035))
        d.ellipse([int(N * 0.40), int(N * 0.40), int(N * 0.60), int(N * 0.60)], fill=(61, 220, 132, 255))
        src = out
    os.makedirs(res_dir, exist_ok=True)
    for dpi, px in ICON_SIZES.items():
        d = os.path.join(res_dir, 'mipmap-' + dpi)
        os.makedirs(d, exist_ok=True)
        src.resize((px, px), Image.LANCZOS).save(os.path.join(d, 'ic_launcher.png'), optimize=True)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--config', required=True)
    ap.add_argument('--outdir', default='/workspace/apk-out')
    ap.add_argument('--json', action='store_true')
    args = ap.parse_args()

    args.outdir = os.path.abspath(args.outdir)
    with open(args.config, encoding='utf-8') as f:
        cfg = json.load(f)
    p = norm_payload(cfg)

    work = '/tmp/apkbuild/' + re.sub(r'[^a-zA-Z0-9._-]', '_', p['packageId'])
    if os.path.isdir(work):
        shutil.rmtree(work)
    for d in ('assets/www', 'res', 'src/' + SHELL_PKG.replace('.', '/'), 'classes', 'dex'):
        os.makedirs(os.path.join(work, d), exist_ok=True)

    # web bundle
    start_path = os.path.join(work, 'assets/www', p['startFile'])
    os.makedirs(os.path.dirname(start_path), exist_ok=True)
    with open(start_path, 'w', encoding='utf-8') as f:
        f.write(p['html'])

    # shim with the module list baked in
    with open(os.path.join(PIPELINE, 'assets/osama-native.js'), encoding='utf-8') as f:
        shim = f.read()
    shim = shim.replace('var __OSAMA_MODULES = [];',
                        'var __OSAMA_MODULES = %s;' % json.dumps(p['modules']), 1)
    with open(os.path.join(work, 'assets/osama-native.js'), 'w', encoding='utf-8') as f:
        f.write(shim)

    # icon
    make_icon(p['icon'], p['name'], p['splash'], os.path.join(work, 'res'))

    # manifest
    perms_xml = '\n'.join('    <uses-permission android:name="%s" />' % x for x in p['permissions'])
    manifest = '''<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="%(pkg)s"
    android:versionCode="%(vc)d"
    android:versionName="%(vn)s">
    <uses-sdk android:minSdkVersion="%(min)d" android:targetSdkVersion="34" />
%(perms)s
    <application
        android:label=%(label)s
        android:icon="@mipmap/ic_launcher"
        android:allowBackup="false"
        android:hardwareAccelerated="true"
        android:supportsRtl="true"
        android:theme="@android:style/Theme.Material.NoActionBar">
        <activity
            android:name="%(shell)s.MainActivity"
            android:exported="true"
            android:label=%(label)s
            android:configChanges="orientation|screenSize|keyboardHidden|screenLayout|smallestScreenSize"
            android:windowSoftInputMode="adjustResize">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
    </application>
</manifest>
''' % {'pkg': p['packageId'], 'vc': p['versionCode'], 'vn': p['versionName'], 'min': p['minSdk'],
       'perms': perms_xml, 'label': java_str(p['appName']), 'shell': SHELL_PKG}
    with open(os.path.join(work, 'AndroidManifest.xml'), 'w', encoding='utf-8') as f:
        f.write(manifest)

    # Config.java
    flags = '\n'.join('    public static final boolean MODULE_%s = %s;' %
                      (m.upper(), 'true' if m in p['modules'] else 'false') for m in MODULES)
    config_java = '''package %(pkg)s;

public class Config {
    public static final String APP_NAME = %(name)s;
    public static final String START_FILE = %(start)s;
    public static final String SPLASH = %(splash)s;
    public static final boolean BACK_BUTTON = %(back)s;
%(flags)s
}
''' % {'pkg': SHELL_PKG, 'name': java_str(p['appName']), 'start': java_str(p['startFile']),
       'splash': java_str(p['splash']), 'back': 'true' if p['backButton'] else 'false', 'flags': flags}
    with open(os.path.join(work, 'src', SHELL_PKG.replace('.', '/'), 'Config.java'), 'w', encoding='utf-8') as f:
        f.write(config_java)

    # shell sources
    for src in os.listdir(os.path.join(PIPELINE, 'shell/src/' + SHELL_PKG.replace('.', '/'))):
        if src.endswith('.java'):
            shutil.copy(os.path.join(PIPELINE, 'shell/src', SHELL_PKG.replace('.', '/'), src),
                        os.path.join(work, 'src', SHELL_PKG.replace('.', '/'), src))

    # build
    sh('aapt2 compile --dir res -o res.zip', cwd=work)
    sh('javac -encoding UTF-8 -source 8 -target 8 -bootclasspath %s -d classes src/%s/*.java'
       % (SDK_JAR, SHELL_PKG.replace('.', '/')), cwd=work)
    sh('d8 --lib %s --min-api %d --output dex classes/%s/*.class' % (SDK_JAR, p['minSdk'], SHELL_PKG.replace('.', '/')), cwd=work)
    sh('aapt2 link -o base.apk -I %s --manifest AndroidManifest.xml res.zip -A assets --auto-add-overlay' % SDK_JAR, cwd=work)
    sh('cd dex && zip -q ../base.apk classes.dex', cwd=work)
    sh('zipalign -f 4 base.apk aligned.apk', cwd=work)
    os.makedirs(args.outdir, exist_ok=True)
    apk_name = '%s-%s.apk' % (p['packageId'], p['versionName'])
    apk_path = os.path.join(args.outdir, apk_name)
    sh('apksigner sign --ks %s --ks-key-alias %s --ks-pass pass:%s --key-pass pass:%s --out %s aligned.apk'
       % (KEYSTORE, KS_ALIAS, KS_PASS, KS_PASS, apk_path), cwd=work)
    sh('apksigner verify %s' % apk_path, cwd=work)

    size = os.path.getsize(apk_path)
    sha = hashlib.sha256(open(apk_path, 'rb').read()).hexdigest()
    result = {
        'apk': apk_path, 'size': size, 'sha256': sha, 'packageId': p['packageId'],
        'versionName': p['versionName'], 'versionCode': p['versionCode'],
        'modules': p['modules'], 'unknownModules': p['unknownModules'],
        'permissions': p['permissions'], 'minSdk': p['minSdk'], 'name': p['appName'],
        'workdir': work,
    }
    print(json.dumps(result, ensure_ascii=False, indent=1))


if __name__ == '__main__':
    main()
