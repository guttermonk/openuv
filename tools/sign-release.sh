#!/usr/bin/env bash
#
# Signs the release APK with a PKCS#11 token (YubiKey PIV slot 9c).
#
# The Android Gradle Plugin cannot drive a PKCS#11 keystore — its signingConfig wants a
# storeFile on disk — so the release APK is built unsigned and signed here instead. That is
# why `assembleRelease` with no keystore.properties is the normal path rather than a
# misconfiguration.
#
# Requires: `nix develop` (for PKCS11_MODULE and the SDK), and services.pcscd.enable = true
# at the system level, since PIV rides on CCID and nothing in this repo can start that
# daemon.
#
# Usage:
#   nix develop --command gradle :app:assembleRelease
#   SIGNING_ALIAS="..." nix develop --command tools/sign-release.sh
#
# Run it without SIGNING_ALIAS once and it will list the aliases the token offers.

set -euo pipefail

: "${PKCS11_MODULE:?not set — run this inside 'nix develop'}"
: "${ANDROID_HOME:?not set — run this inside 'nix develop'}"

cd "$(dirname "$0")/.."

unsigned="app/build/outputs/apk/release/app-release-unsigned.apk"
alias_name="${SIGNING_ALIAS:-}"

# Globbed rather than hardcoded: the flake provides exactly one build-tools version, and
# its number is already pinned in two other places.
build_tools=$(echo "$ANDROID_HOME"/build-tools/*/ | tr -d ' ')

config=""
aligned=""
cleanup() { [[ -n "$config" ]] && rm -f "$config"; [[ -n "$aligned" ]] && rm -f "$aligned"; }
trap cleanup EXIT

if [[ ! -f "$unsigned" ]]; then
    echo "error: $unsigned not found." >&2
    echo "       run: nix develop --command gradle :app:assembleRelease" >&2
    exit 1
fi

# Written at run time on purpose. A committed config would pin a /nix/store path and break
# on the next opensc update.
config=$(mktemp)
cat >"$config" <<EOF
name = YubiKeyPIV
library = $PKCS11_MODULE
slotListIndex = 0
EOF

if [[ -z "$alias_name" ]]; then
    echo "SIGNING_ALIAS is not set. Aliases the token reports:" >&2
    echo >&2
    keytool -list \
        -keystore NONE -storetype PKCS11 \
        -providerClass sun.security.pkcs11.SunPKCS11 -providerArg "$config" \
        2>/dev/null | sed -n 's/^\(.*\), PrivateKeyEntry.*/  \1/p' >&2 ||
        echo "  (none — is pcscd running, and is a key in PIV slot 9c?)" >&2
    echo >&2
    echo "Then: SIGNING_ALIAS='<alias>' $0" >&2
    exit 1
fi

version=$(sed -n 's/.*versionName = "\([^"]*\)".*/\1/p' app/build.gradle.kts | head -1)
output="openuv-${version}.apk"

# apksigner does not align, and aligning after signing invalidates the signature, so this
# has to happen first.
aligned=$(mktemp --suffix=.apk)
"${build_tools}zipalign" -p -f 4 "$unsigned" "$aligned"

# The PIN is prompted for by the token; it is never handled here or stored anywhere.
"${build_tools}apksigner" sign \
    --ks NONE \
    --ks-type PKCS11 \
    --ks-provider-class sun.security.pkcs11.SunPKCS11 \
    --ks-provider-arg "$config" \
    --ks-key-alias "$alias_name" \
    --out "$output" \
    "$aligned"

echo
"${build_tools}apksigner" verify --print-certs --verbose "$output"

echo
echo "signed: $output"
echo "Check the certificate digests above match your previous releases — a mismatch means"
echo "every user would have to uninstall before they could update."
