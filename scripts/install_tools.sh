#!/bin/bash
set -euo pipefail
mkdir -p /tmp/sdk && cd /tmp/sdk
python3 -m pip install --quiet --disable-pip-version-check pillow
curl -sSL -o bt.zip   https://dl.google.com/android/repository/build-tools_r34-linux.zip
curl -sSL -o plat.zip https://dl.google.com/android/repository/platform-36_r02.zip
unzip -q -o bt.zip
unzip -q -o plat.zip
ls -d /tmp/sdk/android-14 /tmp/sdk/android-36 >/dev/null
{
  echo "SDK_BT=/tmp/sdk/android-14"
  echo "SDK_JAR=/tmp/sdk/android-36/android.jar"
  echo "JDK_BIN=${JAVA_HOME}/bin"
} >> "$GITHUB_ENV"
 /tmp/sdk/android-14/aapt2 version | head -1
