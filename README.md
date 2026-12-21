# osama-xo-apk-builder

Builds signed Android APKs from an Osama XO builder payload, on GitHub Actions.

- `make_apk.py` — the pipeline (WebView shell + native bridge, aapt2/d8/apksigner, no Gradle)
- `shell/` — Java shell (`com.osamaxo.shell.MainActivity`), one copy for every app
- `assets/osama-native.js` — `window.OsamaNative` shim over the Java bridge
- `.github/workflows/build-apk.yml` — the build job
- `CONTRACT.md` — full input/output contract, modules, signing, how to add a module

## Trigger

`repository_dispatch` (`event_type: build-apk`) with

```json
{"id":"<client build id>","payload_url":"https://bani-app-XXXX.abdulshafiosama82.workers.dev/"}
```
or `{"id":"…","payload":{ …the whole payload object… }}` (payload must stay under 64 KB;
use `payload_url` for bigger apps).

The workflow writes the APK to a release tagged `b-<id>`, so a client can poll
`GET /repos/<owner>/<repo>/releases/tags/b-<id>` and read `assets[0].browser_download_url`.
The repo is private, so downloading the asset needs a token — that token belongs on the server
(the builder's Cloudflare Worker), never in the page.

## Secrets

| secret | contents |
|---|---|
| `SIGNING_KEYSTORE_B64` | base64 of `osama-apps.jks` |
| `SIGNING_KEYSTORE_PASSWORD` | keystore + key password |
| `SIGNING_KEYSTORE_ALIAS` | `osamaapps` |

The keystore is never committed.
