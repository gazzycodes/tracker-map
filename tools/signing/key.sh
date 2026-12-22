#!/usr/bin/env bash
# The key that signs every released build. Android only installs an update that is signed with the same key,
# so this key must never change and must never be lost.
#
#   key.sh ready           check that the key is there and is the right one, and hand it to the build.
#                          Fails if there is no key: it never makes a new one.
#   key.sh apk FILE.apk    check that a built app is signed with the right key
#
# The key is the repository secret TRACKER_MAP_SIGNING_KEY: the key file as base64. GitHub never shows a secret
# again once it is saved. The key is private: never commit it, print it or attach it to anything.
set -euo pipefail

# SHA-256 of the certificate in every release so far. It is public: anyone can read it from an APK.
RIGHT=1ecf774faf86bcad2ec7339ba65aafdd8a4b19ea3db6d334847fd278ec25b320

KEY="${KEY_FILE:-$HOME/tracker-map-keys/debug.keystore}"

fail() { echo "::error::$*"; exit 1; }

plain() { tr -d ': \r' | tr '[:upper:]' '[:lower:]'; }

case "${1:-}" in
  ready)
    if [ -n "${TRACKER_MAP_SIGNING_KEY:-}" ]; then # from the repository secret
      mkdir -p "$(dirname "$KEY")"
      (umask 077; printf %s "$TRACKER_MAP_SIGNING_KEY" | base64 -di > "$KEY") || fail "The repository secret TRACKER_MAP_SIGNING_KEY can't be read."
      echo "The key comes from the repository secret."
    fi
    [ -f "$KEY" ] || fail "The signing key is missing. No new key is made, because an app signed with a new key would not install over the released ones."
    found=$(keytool -list -v -keystore "$KEY" -storepass android 2>/dev/null | sed -n 's/^.*SHA256: *//p' | head -1 | plain) || true
    [ "$found" = "$RIGHT" ] || fail "This is not the key that Tracker Map releases are signed with. An app signed with it would not install over them, so the build stops here."
    echo "The signing key is the right one."
    if [ -n "${GITHUB_ENV:-}" ]; then echo "TRACKER_MAP_DEBUG_KEYSTORE=$KEY" >> "$GITHUB_ENV"; fi
    ;;
  apk)
    signer=$(ls -d "${ANDROID_HOME:?}"/build-tools/*/apksigner | sort -V | tail -1)
    found=$("$signer" verify --print-certs "$2" | sed -n 's/^.*certificate SHA-256 digest: *//p' | sort -u | plain)
    [ "$found" = "$RIGHT" ] || fail "$2 is not signed with the release key, so it would not install over the released builds."
    echo "$2 is signed with the release key."
    ;;
  *) echo "Usage: key.sh ready | apk FILE.apk"; exit 2 ;;
esac
