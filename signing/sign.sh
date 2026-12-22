#!/usr/bin/env bash
# APK'ni imzolaydi va chiqarishdan oldin tekshiradi.
set -euo pipefail
ks="$1"; in="$2"; out="$3"
bt="$ANDROID_HOME/build-tools/36.0.0"
fail() { echo "::error::$1"; exit 1; }
mkdir -p "$(dirname "$out")"

"$bt/zipalign" -p -f 4 "$in" "$RUNNER_TEMP/aligned.apk"
"$bt/apksigner" sign --ks "$ks" --ks-type PKCS12 --ks-key-alias jarvis --ks-pass env:KEYSTORE_PASSWORD \
  --v4-signing-enabled false --out "$RUNNER_TEMP/signed.apk" "$RUNNER_TEMP/aligned.apk"

got="$("$bt/apksigner" verify --print-certs "$RUNNER_TEMP/signed.apk" | sed -n 's/.*certificate SHA-256 digest: //p' | sort -u)"
[ "$got" = "$(cat signing/cert.sha256)" ] || fail "Imzo doimiy kalitga mos emas: bu APK eskisining ustidan o'rnatilmas edi."

perms="$("$bt/aapt2" dump permissions "$RUNNER_TEMP/signed.apk" | sed -n "s/^uses-permission: name='\([^']*\)'.*/\1/p" | LC_ALL=C sort | tr '\n' ' ')"
[ "$perms" = "android.permission.FOREGROUND_SERVICE android.permission.FOREGROUND_SERVICE_MICROPHONE android.permission.HIDE_OVERLAY_WINDOWS android.permission.INTERNET android.permission.POST_NOTIFICATIONS android.permission.READ_CONTACTS android.permission.RECORD_AUDIO android.permission.USE_BIOMETRIC android.permission.WAKE_LOCK com.android.alarm.permission.SET_ALARM " ] || fail "APK'da kutilmagan ruxsat: $perms"

"$bt/aapt2" dump badging "$RUNNER_TEMP/signed.apk" > "$RUNNER_TEMP/badging.txt"
grep -q "^package: name='uz.jarvis.shaxsiy'" "$RUNNER_TEMP/badging.txt" || fail "Ilova nomi (applicationId) o'zgargan: ma'lumotlar ko'rinmay qolar edi."
! grep -q application-debuggable "$RUNNER_TEMP/badging.txt" || fail "APK debug holatida."

mv "$RUNNER_TEMP/signed.apk" "$out"
(cd "$(dirname "$out")" && sha256sum ./*.apk | tee SHA256.txt)
