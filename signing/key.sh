#!/usr/bin/env bash
# Doimiy imzo kalitini ochadi. Birinchi marta: yaratadi va shifrlab repoga saqlaydi.
# Mavjud kalit hech qachon almashtirilmaydi: aks holda ilovani yangilab bo'lmay qoladi.
set -euo pipefail
umask 077
out="$1"
enc=signing/jarvis.p12.enc
cert=signing/cert.sha256
crypt() { openssl enc -aes-256-cbc -pbkdf2 -iter 1000000 -md sha256 -pass env:KEYSTORE_PASSWORD "$@"; }
print_cert() {
  keytool -exportcert -keystore "$1" -storetype PKCS12 -alias jarvis -storepass:env KEYSTORE_PASSWORD | sha256sum | cut -d' ' -f1
}

if [ -f "$enc" ] && [ -f "$cert" ]; then
  crypt -d -in "$enc" -out "$out" || { echo "::error::Imzo kaliti ochilmadi: KEYSTORE_PASSWORD o'zgargan. Eski parolni qaytaring."; exit 1; }
  [ "$(print_cert "$out")" = "$(cat "$cert")" ] || { echo "::error::Imzo kaliti cert.sha256 ga mos emas."; exit 1; }
  exit 0
fi
if [ -e "$enc" ] || [ -e "$cert" ] || [ -n "$(git log --format=%h -1 -- "$enc" "$cert")" ]; then
  echo "::error::Imzo kaliti avval bo'lgan, hozir to'liq emas. Uni git tarixidan tiklang, yangisi yaratilmaydi."
  exit 1
fi

keytool -genkeypair -keystore "$out" -storetype PKCS12 -alias jarvis -keyalg RSA -keysize 4096 \
  -validity 18000 -dname "CN=Jarvis" -storepass:env KEYSTORE_PASSWORD
crypt -salt -in "$out" -out "$enc"
print_cert "$out" > "$cert"
git config user.name "github-actions[bot]"
git config user.email "41898282+github-actions[bot]@users.noreply.github.com"
git add "$enc" "$cert"
git commit -q -m "Doimiy imzo kaliti (shifrlangan)"
# Saqlanmasa, shu kalit bilan APK ham chiqmaydi.
git push -q origin HEAD:main
