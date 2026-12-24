#!/usr/bin/env bash
# Creates the app's permanent release key once, outside the repository, and points the
# git-ignored keystore.properties at it. Nothing secret is printed.
#
# Back up the folder it names: without this key, installed copies can never be updated again.
set -euo pipefail
cd "$(dirname "$0")/.."
. scripts/github.sh

[ ! -f keystore.properties ] || die "keystore.properties already exists: keep using that key"
git check-ignore -q keystore.properties || die "add keystore.properties to .gitignore first"
keytool="${JAVA_HOME:+$JAVA_HOME/bin/}keytool"
dir="$HOME/.TimaMobileAssistant-signing"
[ ! -e "$dir/release.jks" ] || die "$dir/release.jks already exists: write keystore.properties for it instead"

umask 077
mkdir -p "$dir"
store="$dir/release.jks"
command -v cygpath >/dev/null && store=$(cygpath -m "$store")
KEY_PASS=$("$PY" -I -c "import secrets; print(secrets.token_urlsafe(32))" | tr -d '\r')
export KEY_PASS
"$keytool" -genkeypair -keystore "$store" -storetype PKCS12 -alias release -keyalg RSA -keysize 4096 \
  -validity 18250 -dname "CN=TimaMobileAssistant" -storepass:env KEY_PASS -keypass:env KEY_PASS 2>/dev/null
printf 'storeFile=%s\nstorePassword=%s\nkeyAlias=release\nkeyPassword=%s\n' "$store" "$KEY_PASS" "$KEY_PASS" > keystore.properties
cp keystore.properties "$dir/keystore.properties"
echo "Created the release key in $dir. Back up that folder and never publish it."
