#!/usr/bin/env bash
# Signs app files with a throwaway key, so that simulated phones accept them. Files signed by the same
# machine can update each other. Never used for a published app: that is sign_release.sh.
# Usage: sign_for_testing.sh <input.apk> <output.apk>
set -euo pipefail

if [ ! -f throwaway.p12 ]; then
  keytool -genkeypair -keystore throwaway.p12 -storepass throwaway -alias test -keyalg RSA -dname CN=test
fi
"$(ls -d "$ANDROID_HOME"/build-tools/*/ | sort -V | tail -1)/apksigner" sign \
  --ks throwaway.p12 --ks-pass pass:throwaway --out "$2" "$1"
