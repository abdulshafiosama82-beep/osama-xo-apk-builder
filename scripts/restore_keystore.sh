#!/bin/bash
set -euo pipefail
if [ -z "${KEYSTORE_B64:-}" ]; then echo "missing secret SIGNING_KEYSTORE_B64" >&2; exit 1; fi
mkdir -p signing
printf '%s' "$KEYSTORE_B64" | base64 -d > signing/osama-apps.jks
chmod 600 signing/osama-apps.jks
keytool -list -keystore signing/osama-apps.jks -storepass "${KEYSTORE_PASSWORD:-OsamaApps2026Key}" | tail -2
