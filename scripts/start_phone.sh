#!/usr/bin/env bash
# Starts a simulated phone with a Pixel 9 Pro's screen on a GitHub machine, and waits until it's ready.
# Its log goes to emulator.log.
set -euo pipefail

IMAGE='system-images;android-36;google_apis;x86_64'
export ANDROID_AVD_HOME=$PWD/avd
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$PATH"

sudo chmod 666 /dev/kvm
mkdir -p "$ANDROID_AVD_HOME"
echo "$ANDROID_HOME/platform-tools" >>"$GITHUB_PATH"
# Google's download can arrive damaged. Start it afresh then, up to three times.
for tries_left in 2 1 0; do
  if (yes || true) | sdkmanager --install emulator "$IMAGE" >/dev/null; then break; fi
  if [ "$tries_left" = 0 ]; then echo "FAILED: the simulated phone couldn't be downloaded"; exit 1; fi
  rm -rf "$ANDROID_HOME/.temp" "$ANDROID_HOME/.downloadIntermediates"
  sleep 10
done
echo no | avdmanager create avd --name pixel --package "$IMAGE"
# The screen of a Pixel 9 Pro. The runner's tools are too old to know that phone by name.
printf '%s\n' hw.lcd.width=1280 hw.lcd.height=2856 hw.lcd.density=480 hw.ramSize=4096 >>"$ANDROID_AVD_HOME/pixel.avd/config.ini"
emulator -list-avds | grep -qx pixel
# Hang a made-up package, with a barcode and a nutrition label, in the pretend room that the simulated camera looks at.
cp "$(dirname "$0")/sample-package.png" "$ANDROID_HOME/emulator/resources/"
printf '%s\n' '' 'poster package' 'size 1.2 1.2' 'position 0 0 -1.8' 'rotation 0 0 0' 'default sample-package.png' \
  >>"$ANDROID_HOME/emulator/resources/Toren1BD.posters"
nohup emulator -avd pixel -camera-back virtualscene -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader_indirect >emulator.log 2>&1 &
timeout 300 adb wait-for-device shell 'until [ "$(getprop sys.boot_completed)" = 1 ]; do sleep 2; done'
# Its connection can drop once more in the first seconds after that, and each time its administrator comes or goes.
# Go on when it has answered for 10 seconds in a row.
wait_until_steady() {
  timeout 120 bash -c 'steady=0; until [ "$steady" = 10 ]; do if adb shell true; then steady=$((steady + 1)); else steady=0; fi; sleep 1; done'
}
# Asking for the administrator can fail when the connection drops at that very moment, so ask again.
become() {
  timeout 60 bash -c 'until adb "$0"; do sleep 2; done' "$1"
  wait_until_steady
}
wait_until_steady
# Always start at noon. A check that runs past midnight fails, because the new day has nothing logged yet.
become root
adb shell settings put global auto_time 0
adb shell date "$(adb shell date +%m%d)1200$(adb shell date +%Y).00"
become unroot
