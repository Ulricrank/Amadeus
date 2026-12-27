#!/usr/bin/env bash
set -euo pipefail
umask 077
: "${UPDATE_ID:?}" "${UPDATE_CODE:?}" "${CERT_SHA256:?}" "${KEY_ALIAS:?}" "${STORE_PASS:?}" "${KEY_PASS:?}"
[[ "$CERT_SHA256" =~ ^[A-Fa-f0-9]{64}$ ]]
[[ "$UPDATE_CODE" =~ ^[1-9][0-9]*$ ]]
signer=$(find "$ANDROID_HOME/build-tools" -type f -name apksigner | sort -V | tail -1)
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
"$signer" sign --ks "$1" --ks-key-alias "$KEY_ALIAS" --ks-pass env:STORE_PASS --key-pass env:KEY_PASS --out "$out/signed.apk" "$2"
"$signer" verify --print-certs "$out/signed.apk" > "$out/cert"
digest=$(awk '/certificate SHA-256 digest:/ {print $NF}' "$out/cert")
[[ "${digest,,}" == "${CERT_SHA256,,}" ]] || { echo "Signing certificate mismatch"; exit 1; }
"$(dirname "$signer")/aapt" dump badging "$out/signed.apk" > "$out/info"
grep -F "package: name='$UPDATE_ID' versionCode='$UPDATE_CODE'" "$out/info"
grep -E "^native-code: 'arm64-v8a'[[:space:]]*$" "$out/info"
if grep -q '^application-debuggable' "$out/info"; then exit 1; fi
cp "$out/signed.apk" "$3"
sha256sum "$3"
