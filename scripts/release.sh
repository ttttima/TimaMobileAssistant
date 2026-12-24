#!/usr/bin/env bash
# Builds a signed release APK on this machine and publishes it as a GitHub release, which the
# app's updater then offers to every installed copy.
#
#   bash scripts/release.sh v1.2.3 [notes.md]
#
# Needs: keystore.properties (the permanent release key, never committed), a clean working
# tree already pushed to origin/main, and a GitHub login that can write to the repository.
set -euo pipefail
cd "$(dirname "$0")/.."
. scripts/github.sh
BRANCH="main"
# Android Studio brings its own Java, which is often the only one on a PC.
if [ -z "${JAVA_HOME:-}" ] && ! command -v java >/dev/null; then
  for d in "/c/Program Files/Android/Android Studio/jbr" "/Applications/Android Studio.app/Contents/jbr/Contents/Home" /opt/android-studio/jbr; do
    [ -d "$d" ] && export JAVA_HOME="$d" && break
  done
  [ -n "${JAVA_HOME:-}" ] || die "Java not found: set JAVA_HOME"
fi
MODULE="app"
CERT_FILE="scripts/release-cert.sha256"

tag="${1:-}"
notes_file="${2:-}"
[[ "$tag" =~ ^v([0-9]+)\.([0-9]+)\.([0-9]+)$ ]] || die "usage: scripts/release.sh vMAJOR.MINOR.PATCH [notes.md]"
minor=$((10#${BASH_REMATCH[2]})); patch=$((10#${BASH_REMATCH[3]}))
(( minor <= 99 && patch <= 99 )) || die "minor and patch must be 0-99"
code=$(( 10#${BASH_REMATCH[1]} * 10000 + minor * 100 + patch )) # same rule as Releases.kt
name="${tag#v}"

[ -z "$notes_file" ] || [ -f "$notes_file" ] || die "$notes_file not found"
[ -f keystore.properties ] || die "keystore.properties is missing: see scripts/make-signing-key.sh"
[ -z "$(git status --porcelain --untracked-files=no)" ] || die "commit your changes first"
git fetch -q origin "$BRANCH" --tags
head=$(git rev-parse HEAD)
[ "$head" = "$(git rev-parse FETCH_HEAD)" ] || die "HEAD is not origin/$BRANCH: push first"
! git rev-parse -q --verify "refs/tags/$tag" >/dev/null || die "tag $tag already exists"

# Big files the app downloads once must be reachable before anyone gets this version.
assets=$(find "$MODULE/src/main" -name RemoteAssets.kt -path '*/update/*')
if [ -n "$assets" ]; then
  while read -r file sha; do
    hosted "$WEB/releases/download/asset-${sha:0:12}/$file" || die "$file is not hosted: run scripts/host-asset.sh on it"
    echo "$file is hosted"
  done < <(sed -nE 's/^ *RemoteAsset\("([^"]+)", *"([0-9a-f]{64})".*/\1 \2/p' "$assets")
fi

echo "Building $tag (versionCode $code)..."
VERSION_CODE=$code VERSION_NAME=$name ./gradlew --console=plain -q ":$MODULE:testDebugUnitTest" ":$MODULE:assembleRelease"

apk=$(find "$MODULE/build/outputs/apk/release" -name '*.apk' | head -1)
[ -n "$apk" ] || die "no release APK was built"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$(sed -n 's/^sdk\.dir=//p' local.properties 2>/dev/null | sed 's/\\:/:/g; s/\\\\/\//g' | tr -d '\r')}}"
tool() { ls "$sdk"/build-tools/*/"$1" "$sdk"/build-tools/*/"$1".bat "$sdk"/build-tools/*/"$1".exe 2>/dev/null | sort -V | tail -1; }

# A wrong versionCode would offer the same update for ever.
"$(tool aapt2)" dump badging "$apk" | tr -d '\r' | grep "^package:" | grep -q "versionCode='$code'" ||
  die "the APK does not have versionCode $code: read VERSION_CODE in $MODULE/build.gradle(.kts)"

# Android only updates an app signed with the key it was installed with.
certs=$("$(tool apksigner)" verify --print-certs "$apk" | tr -d '\r')
grep -q "CN=Android Debug" <<<"$certs" && die "the APK is signed with the debug key: check keystore.properties"
cert=$(awk '/certificate SHA-256 digest/ {print $NF; exit}' <<<"$certs")
[ -n "$cert" ] || die "could not read the APK's certificate"
if [ -f "$CERT_FILE" ]; then
  [ "$cert" = "$(tr -d '[:space:]' < "$CERT_FILE")" ] || die "signed with a different key than earlier releases ($CERT_FILE): installed copies could not update"
else
  echo "$cert" > "$CERT_FILE"
  echo "First release: commit $CERT_FILE, later releases are checked against it"
fi

size=$(wc -c < "$apk" | tr -d ' ')
echo "APK: $((size / 1000)) kB"
if (( size > 40000000 )); then
  echo "Every update downloads all of it. Biggest files inside:"
  "$PY" -I -c "import sys,zipfile; [print(f'  {i.compress_size//1000:>8} kB  {i.filename}') for i in sorted(zipfile.ZipFile(sys.argv[1]).infolist(), key=lambda i: -i.compress_size)[:5]]" "$apk"
fi

github_login
payload=$("$PY" -I - "$tag" "$head" "TimaMobileAssistant $name" "$notes_file" <<'PY'
import json, sys
tag, head, title, notes_file = sys.argv[1:5]
body = open(notes_file, encoding="utf-8").read() if notes_file else ""
print(json.dumps({"tag_name": tag, "target_commitish": head, "name": title, "body": body,
                  "draft": True, "generate_release_notes": not body}))
PY
)
# A draft until the APK is uploaded, so the app never sees a release without one.
id=$(api POST "$API/releases" -d "$payload" | json id)
echo "Uploading..."
api POST "$UPLOADS/releases/$id/assets?name=TimaMobileAssistant-$tag.apk" -o /dev/null \
  -H "Content-Type: application/vnd.android.package-archive" --data-binary @"$apk"
api PATCH "$API/releases/$id" -o /dev/null -d '{"draft": false, "prerelease": false, "make_latest": "true"}'
echo "Published $WEB/releases/tag/$tag"
