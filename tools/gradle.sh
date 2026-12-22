#!/usr/bin/env bash
# Kutubxona serverlari ba'zan javob bermaydi: faqat shunday xatoda qayta urinadi.
set -uo pipefail
for n in 1 2 3; do
  gradle --no-daemon "$@" 2>&1 | tee gradle.log && exit 0
  grep -qE "was not found in any of the following|Could not (GET|HEAD|resolve|download)|Read timed out|Connection reset" gradle.log || exit 1
  echo "::warning::Kutubxona serveri javob bermadi, qayta urinish ($n)"
  sleep $((n * 20))
done
exit 1
