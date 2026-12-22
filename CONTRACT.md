# Osama XO APK pipeline — contract

Turns a builder payload (one app: HTML + name + package id + chosen native modules) into a
signed, offline Android APK. No Gradle, no Android Studio: `aapt2` + `javac` + `d8` + `apksigner`
from Google's own build tools, driven by one Python script.

```
/workspace/apk-pipeline/
  make_apk.py                      # the whole pipeline
  shell/src/com/osamaxo/shell/MainActivity.java   # WebView shell + native bridge
  assets/osama-native.js           # JS shim: window.OsamaNative over the Java bridge
  CONTRACT.md                      # this file
/workspace/osama-apps-signing/osama-apps.jks     # signing key (shared with the WiFi app)
/workspace/apk-out/<packageId>-<versionName>.apk  # output
```

## 1. Build one APK

```bash
cd /workspace/apk-pipeline
python3 make_apk.py --config /tmp/payload.json
```

Or straight from a builder request link, in one command:

```bash
./build_from_request.sh 'https://bani-ai-api.abdulshafiosama82.workers.dev/p/bani-app-XXXX'
```

`--config` is the payload JSON exactly as the builder embeds it (see §2). `--outdir` defaults to
`/workspace/apk-out`. The script prints one JSON object:

```json
{"apk":"/workspace/apk-out/com.osamaxo.appgusf-1.0.0.apk","size":46024,
 "sha256":"…","packageId":"com.osamaxo.appgusf","versionName":"1.0.0","versionCode":1,
 "modules":["notify","vibrate","device"],"unknownModules":[],
 "permissions":["android.permission.ACCESS_NETWORK_STATE","android.permission.POST_NOTIFICATIONS","android.permission.VIBRATE"],
 "minSdk":24,"name":"آلة حاسبة بأزرار كبيرة، تحفظ","workdir":"/tmp/apkbuild/com.osamaxo.appgusf"}
```

Any build error exits non-zero with `ERROR: …` on stderr (bad package id, missing html, aapt2/d8/apksigner failure).

## 2. Input payload

The builder publishes a request page. Fetch it, then read the base64 JSON out of `<pre id="payload">`:

```bash
# 1) gateway (this one only redirects; it does not carry the payload)
curl -sSL 'https://bani-ai-api.abdulshafiosama82.workers.dev/p/bani-app-3eb759dc'
#    -> "بيتجهّز…" page whose script redirects to the app subdomain
# 2) the app page carries the payload
curl -sSL -o app.html 'https://bani-app-3eb759dc.abdulshafiosama82.workers.dev/'
python3 - <<'PY'
import re, base64, json
h = open('/tmp/app.html', encoding='utf-8', errors='replace').read()
raw = re.search(r'<pre[^>]*id="payload"[^>]*>(.*?)</pre>', h, re.S).group(1).strip()
json.dump(json.loads(base64.b64decode(raw)), open('/tmp/payload.json', 'w', encoding='utf-8'), ensure_ascii=False)
PY
```

Payload keys used (others are ignored):

| key | use |
|---|---|
| `name` | APK label, notification channel name |
| `packageId` | Android application id (must be a valid dotted id) |
| `versionName`, `versionCode` | APK version |
| `minSdk` | default 24 |
| `startFile` | file inside the bundle to load, default `index.html` |
| `html` | the whole app, written to `assets/www/<startFile>`; must be self-contained (no CDN) |
| `icon` | base64 PNG or `data:` URL; empty → generated gradient icon |
| `modules` | any of `wifi`, `bluetooth`, `notify`, `torch`, `vibrate`, `device` |
| `permissions` | extra permissions (with or without the `android.permission.` prefix); merged with the module's own |
| `finish.splash.color` | window background while the WebView loads |
| `finish.backButton` | true → hardware back walks WebView history first |
| `finish.appName` | label override |

No `INTERNET` permission is added unless the payload asks for it. The HTML runs from
`file:///android_asset/www/<startFile>`, so it works with no network.

## 3. Signing

- keystore: `/workspace/osama-apps-signing/osama-apps.jks`
- alias `osamaapps`, store and key password `OsamaApps2026Key` (also in `README.txt` next to it)
- certificate SHA-256 `f334e199c2d37702d14ce2471f6b7ab212cdbb106f60fa2ac88e24a1f09bf07b` — same key as
  «محلل شبكات الواي فاي», so updates install over the previous build. Keep it: a new key means the
  phone refuses to install over the old app until it is uninstalled.

## 4. Native bridge

Java side: `web.addJavascriptInterface(new Bridge(), "__OsamaBridge")`. JS side: `assets/osama-native.js`
exposes the friendly, nested `window.OsamaNative` and fires `window` event `osamanative:ready`.

Every call returns a JSON envelope `{code, data}` or `{code, message}`:

| code | meaning |
|---|---|
| `OK` | real data in `data` |
| `PENDING` | permission dialog opened; the result arrives later via `window.__osamaResolve(id, json)` |
| `DENIED` | the user refused the Android permission (nothing is faked) |
| `UNAVAILABLE` | hardware/module missing, radio off, or the module is not in this build |
| `ERROR` | the call ran and failed |

JS API (only the modules listed in the payload are defined):

```js
await OsamaNative.wifi.scan()        // [{ssid,bssid,rssi,frequency,channelWidth,capabilities}]
OsamaNative.wifi.available           // boolean
await OsamaNative.bluetooth.scan()   // [{name,address,rssi}]  (8s discovery window)
OsamaNative.notify.permission        // 'granted' | 'prompt'
await OsamaNative.notify.request()   // asks POST_NOTIFICATIONS with an Arabic explanation
await OsamaNative.notify.show({title, body})
await OsamaNative.torch.on() / .off()
OsamaNative.torch.state              // boolean
await OsamaNative.vibrate.buzz(200)
await OsamaNative.device.info()      // {model, android, battery, charging}
```

Each module asks its Android runtime permission first, behind an Arabic dialog that says why
(`permissionRationale` text from the payload is the source for `notify`).

| module | permissions requested | real source |
|---|---|---|
| `wifi` | ACCESS_FINE_LOCATION (+ NEARBY_WIFI_DEVICES on 33+) | `WifiManager.startScan` + `getScanResults` |
| `bluetooth` | BLUETOOTH_SCAN + BLUETOOTH_CONNECT on 31+ | `BluetoothAdapter.startDiscovery` |
| `notify` | POST_NOTIFICATIONS on 33+ | `NotificationManager` |
| `torch` | CAMERA | `CameraManager.setTorchMode` |
| `vibrate` | — | `Vibrator` |
| `device` | — | `Build`, `BatteryManager` |


## 4b. Back button and freshness (shell behaviour)

Hardware back does **not** walk WebView history. The shell evaluates

```js
window.baniBack() === true
```

and only calls `finish()` when the page returns anything other than `true` (including when
`baniBack` is not defined). The page owns the navigation order — panel → editor/preview →
project → home — so every generated app should define:

```js
window.baniBack = function () {
  // close the top-most thing; return true if you handled it
  return false; // nothing left to close: the app exits
};
```

Freshness: the shell loads `file:///android_asset/www/<startFile>` on every launch, sets
`WebSettings.LOAD_NO_CACHE`, and calls `clearCache(true)` + `clearHistory()` before loading, so it
never lands on a stale cached page or restores the last preview. WebView state is never saved or
restored. `localStorage`/DOM storage is left intact on purpose — apps that save data (the
calculator, for one) keep it.

Updating an installed app needs a higher `versionCode` in the payload; the same signing key makes
the new APK install over the old one.

## 5. Adding a module

1. `make_apk.py`: add its permissions to `MODULE_PERMS`.
2. `MainActivity.java`: add a `@JavascriptInterface` method returning `ok(...)`, `code("DENIED"|"UNAVAILABLE"|"ERROR", "بالعربي")`,
   or `code("PENDING", null)` plus a later `resolve(reqId, json)` when a permission dialog is involved
   (use `withPermissions(module, reqId, perms, "شرح بالعربي", action)`).
3. `MainActivity.java`: add the module to `hasModule` and a `Config.MODULE_<NAME>` flag.
4. `assets/osama-native.js`: add `if (has('name')) api.name = { … }` calling the new bridge methods.
5. `make_apk.py`: add the name to `MODULES`.
6. Rebuild and confirm with a payload that lists the new module; the manifest should carry its permissions.

## 6. Known-good run (verified 2026-12-21)

Sample request `bani-app-3eb759dc` («آلة حاسبة بأزرار كبيرة، تحفظ», modules notify/vibrate/device):

```
apk      /workspace/apk-out/com.osamaxo.appgusf-1.0.0.apk
size     46,024 bytes  (stable between builds)
sha256   changes every build (zip entry timestamps); size and contents are stable
manifest com.osamaxo.appgusf, versionCode 1, versionName 1.0.0, minSdk 24, targetSdk 34
perms    ACCESS_NETWORK_STATE, POST_NOTIFICATIONS, VIBRATE (no INTERNET)
assets   www/index.html (19,983 bytes), osama-native.js with ["notify","vibrate","device"]
signer   CN=Osama XO … SHA-256 f334e199…9bf07b
```

What was checked: `apksigner verify` passes; manifest badging matches the payload; assets are inside
the APK; the shim's contract was executed under Node with a mock bridge (13 checks: OK resolves,
DENIED/UNAVAILABLE reject with the right code, PENDING→`__osamaResolve` resolves, `permission`/`state`/
`available` getters, module gating, missing-bridge rejection).

What could not be checked here: no phone and no emulator (no KVM), so the APK has not been seen
rendering or making a real scan/notification. That last confirmation has to come from the device.

## 7. Toolchain (if the sandbox is rebuilt)

```bash
mkdir -p /tmp/sdk && cd /tmp/sdk
curl -sSL -o bt.zip   https://dl.google.com/android/repository/build-tools_r34-linux.zip
curl -sSL -o plat.zip https://dl.google.com/android/repository/platform-36_r02.zip
curl -sSL -o jdk.tar.gz "https://api.adoptium.net/v3/binary/latest/17/ga/linux/x64/jdk/hotspot/normal/eclipse"
unzip -q bt.zip; unzip -q plat.zip; tar xzf jdk.tar.gz
# build-tools land in /tmp/sdk/android-14, platform in /tmp/sdk/android-36, JDK in /tmp/sdk/jdk-17.0.21.1+2
```

`make_apk.py` hard-codes those three paths; change `SDK_BT`, `SDK_JAR`, `JDK_BIN` at the top if they move.
