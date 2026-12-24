#!/usr/bin/env bash
# Signs the app with the owner's key and checks that it is the right key.
# Usage: SIGNING_KEY=<password:base64 keystore> sign_release.sh <unsigned.apk> <signed.apk>
#
# Android only installs an update over the app if both were signed with the same key. A different key would
# mean uninstalling first, which erases everything logged, so the expected key is checked here every time.
set -euo pipefail

EXPECTED_KEY=3de912b50b399ae4d9a574a9ef3b8e7a5a51853f953c89e1929bfd2999172aa8

tools=$(ls -d "$ANDROID_HOME"/build-tools/*/ | sort -V | tail -1)
keystore=$(mktemp)
trap 'rm -f "$keystore"' EXIT
export KEY_PASSWORD=${SIGNING_KEY%%:*}
echo "::add-mask::$KEY_PASSWORD"
base64 -d <<<"${SIGNING_KEY#*:}" >"$keystore"

"$tools/apksigner" sign --ks "$keystore" --ks-type PKCS12 --ks-key-alias thelab \
  --ks-pass env:KEY_PASSWORD --out "$2" "$1"

actual=$("$tools/apksigner" verify --print-certs "$2" | sed -n 's/.*certificate SHA-256 digest: //p' | head -1)
if [ "$actual" != "$EXPECTED_KEY" ]; then
  rm -f "$2"
  echo "The SIGNING_KEY secret is not this app's key. Nothing was published." >&2
  exit 1
fi
