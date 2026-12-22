#!/usr/bin/env bash
# Ilovani emulyatorda ochib, bosib chiqadi. Foydalanish: emulyator.sh API app.apk test.apk
set -uo pipefail
api="$1"; app="$2"; test="$3"
sdk="$ANDROID_HOME"; bt="$sdk/build-tools/36.0.0"; img="system-images;android-$api;google_apis;x86_64"
mkdir -p natija
# avdmanager va emulator turli papkalarga qaramasin.
export ANDROID_AVD_HOME="$HOME/.android/avd"; mkdir -p "$ANDROID_AVD_HOME"
yes 2>/dev/null | "$sdk/cmdline-tools/latest/bin/sdkmanager" "$img" emulator platform-tools > natija/sdk.txt 2>&1 || true
echo no | "$sdk/cmdline-tools/latest/bin/avdmanager" create avd -f -n t -k "$img" -d pixel_6 || exit 1
"$sdk/emulator/emulator" -avd t -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader_indirect -memory 3072 > natija/emulyator.txt 2>&1 &
export PATH="$sdk/platform-tools:$PATH"
timeout 300 adb wait-for-device || { tail -20 natija/emulyator.txt; exit 1; }
for i in $(seq 1 150); do [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 2; done
sleep 10
keytool -genkeypair -keystore k.p12 -storetype PKCS12 -alias t -keyalg RSA -keysize 2048 -dname CN=sinov -storepass sinov123 2>/dev/null
for a in "$app" "$test"; do "$bt/zipalign" -p -f 4 "$a" t.apk; "$bt/apksigner" sign --ks k.p12 --ks-pass pass:sinov123 --out "s-$(basename "$a")" t.apk; adb install -r -g "s-$(basename "$a")" || exit 1; done
adb shell locksettings set-pin 1234
adb shell settings put global hidden_api_policy 1 || true
adb shell svc power stayon true
adb shell input keyevent KEYCODE_WAKEUP; adb shell wm dismiss-keyguard; sleep 1; adb shell input text 1234; adb shell input keyevent KEYCODE_ENTER; sleep 3
adb logcat -c
timeout 1200 adb shell am instrument -w uz.jarvis.shaxsiy.test/uz.jarvis.app.Check | tee natija/natija.txt
adb logcat -d > natija/logcat.txt
adb pull /sdcard/Android/data/uz.jarvis.shaxsiy/files/rasm natija/ > /dev/null 2>&1 || true
echo "--- yiqilishlar"; grep -A25 'FATAL EXCEPTION' natija/logcat.txt | head -60
adb emu kill > /dev/null 2>&1 || true
grep -q "NATIJA: hammasi o'tdi" natija/natija.txt && ! grep -q 'FATAL EXCEPTION' natija/logcat.txt
