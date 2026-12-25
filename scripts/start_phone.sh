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
(yes || true) | sdkmanager --install emulator "$IMAGE" >/dev/null
echo no | avdmanager create avd --name pixel --package "$IMAGE"
# The screen of a Pixel 9 Pro. The runner's tools are too old to know that phone by name.
printf '%s\n' hw.lcd.width=1280 hw.lcd.height=2856 hw.lcd.density=480 hw.ramSize=4096 >>"$ANDROID_AVD_HOME/pixel.avd/config.ini"
emulator -list-avds | grep -qx pixel
# Hang a made-up barcode in the pretend room that the simulated camera looks at.
cp "$(dirname "$0")/sample-barcode.png" "$ANDROID_HOME/emulator/resources/"
printf '%s\n' '' 'poster barcode' 'size 1.2 1.2' 'position 0 0 -1.8' 'rotation 0 0 0' 'default sample-barcode.png' \
  >>"$ANDROID_HOME/emulator/resources/Toren1BD.posters"
nohup emulator -avd pixel -camera-back virtualscene -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader_indirect >emulator.log 2>&1 &
timeout 300 adb wait-for-device shell 'until [ "$(getprop sys.boot_completed)" = 1 ]; do sleep 2; done'
# Right after starting, the connection can drop once more, and then the next command fails. Go on once it has held for 10 seconds.
timeout 120 bash -c 'held=0; while [ $held -lt 10 ]; do if adb shell true 2>/dev/null; then held=$((held + 1)); else held=0; fi; sleep 1; done'
