# Shared by release.sh and host-asset.sh; source it, do not run it.
REPO="ttttima/TimaMobileAssistant"
API="${GITHUB_API:-https://api.github.com}/repos/$REPO"
UPLOADS="${GITHUB_UPLOADS:-https://uploads.github.com}/repos/$REPO"
WEB="${GITHUB_WEB:-https://github.com}/$REPO"

die() { echo "$(basename "$0" .sh): $*" >&2; exit 1; }

# The first Python that really runs (on Windows, python3 can be a stub that opens the Store).
PY=""
for p in python3 python; do "$p" -c "" >/dev/null 2>&1 && { PY="$p"; break; }; done
[ -n "$PY" ] || die "Python 3 is needed"
json() { "$PY" -I -c "import json,sys; print(json.load(sys.stdin).get('$1',''))" | tr -d '\r'; }

# Writes the login to $AUTH, a file for curl's -H @file. The token is never printed or passed
# as an argument. Order: $GITHUB_TOKEN, the gh command line, Git's credential manager.
github_login() {
  local token="${GITHUB_TOKEN:-}"
  [ -n "$token" ] || token=$(gh auth token 2>/dev/null || true)
  if [ -z "$token" ]; then
    token=$(printf 'protocol=https\nhost=github.com\nusername=%s\n\n' "${REPO%%/*}" |
      GIT_TERMINAL_PROMPT=0 GCM_INTERACTIVE=never git credential fill 2>/dev/null | sed -n 's/^password=//p' || true)
  fi
  [ -n "$token" ] || die "no GitHub login found: run 'gh auth login', or push once so Git stores one"
  AUTH=$(mktemp); trap 'rm -f "$AUTH"' EXIT
  printf 'Authorization: Bearer %s\n' "$token" > "$AUTH"
}

# api METHOD URL [curl arguments...]: prints the answer, fails on an HTTP error.
api() { local m="$1" u="$2"; shift 2; curl -sS --fail-with-body -X "$m" -H @"$AUTH" -H "Accept: application/vnd.github+json" "$@" "$u"; }

# hosted URL: succeeds if anyone can download it.
hosted() { [ "$(curl -s -o /dev/null -w '%{http_code}' -I -L "$1")" = 200 ]; }
