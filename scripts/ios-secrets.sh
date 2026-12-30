#!/usr/bin/env bash
# Puts what's needed to send Toka to TestFlight on GitHub, as secrets of
# serika-dev/toka-mobile, in the environment "release" that only main may use.
# Checks each file first, prints nothing secret, and keeps no copies. Needs gh (signed in), openssl and python3.
#   bash scripts/ios-secrets.sh        both
#   bash scripts/ios-secrets.sh 2      only that one
# PLIST, P8 and ISSUER can hold answers to start from; Enter accepts them.
set -euo pipefail
REPO=serika-dev/toka-mobile APP=dev.serika.toka
gh auth status > /dev/null 2>&1 || { echo "Sign in first: gh auth login"; exit 1; }

wants() { [ -z "$STEPS" ] || [[ " $STEPS " == *" $1 "* ]]; }
STEPS="$*"

ask() { # ask QUESTION [START]: a path, typed or dragged into the terminal. Empty skips.
  local p; if [ -n "${2:-}" ]; then read -r -e -i "$2" -p "$1 (Enter to use it): " p; else read -r -e -p "$1 (Enter to skip): " p; fi
  p=${p#file://}; p=${p%"${p##*[![:space:]]}"}; p=${p#[\'\"]}; p=${p%[\'\"]}; p=${p/#\~/$HOME}
  [ -z "$p" ] || [ -f "$p" ] || { echo "  There's no file $p" >&2; exit 1; }
  printf '%s' "$p"
}
put() { gh secret set "$1" -R "$REPO" --env release > /dev/null && echo "  ✓ $1"; }

if wants 1; then
echo "1. Firebase: GoogleService-Info.plist of 'Toka iOS' (Project settings, General)"
f=$(ask "   File" "${PLIST:-}"); if [ -n "$f" ]; then
  python3 -I -c 'import plistlib,sys; i=plistlib.load(open(sys.argv[1],"rb")).get("BUNDLE_ID"); sys.exit(None if i==sys.argv[2] else f"  This one is for {i}")' "$f" "$APP"
  base64 -w0 "$f" | put IOS_GOOGLE_SERVICE_INFO_PLIST_BASE64
fi
fi

if wants 2; then
echo "2. App Store Connect: the API key (AuthKey_….p8, with the Admin role)"
f=$(ask "   File" "${P8:-}"); if [ -n "$f" ]; then
  grep -q "BEGIN PRIVATE KEY" "$f" || { echo "  That isn't a .p8 key"; exit 1; }
  id=$(basename "$f" .p8); id=${id#AuthKey_}
  read -r -e -i "$id" -p "   Key ID: " id
  [[ $id =~ ^[A-Z0-9]{8,14}$ ]] || { echo "  A Key ID looks like 2X9R4HXF34"; exit 1; }
  read -r -e -i "${ISSUER:-}" -p "   Issuer ID (Users and Access, Integrations): " issuer
  [[ $issuer =~ ^[0-9a-f-]{36}$ ]] || { echo "  An Issuer ID looks like 57246542-96fe-1a63-e053-0824d011072a"; exit 1; }
  printf '%s' "$id" | put ASC_KEY_ID
  printf '%s' "$issuer" | put ASC_ISSUER_ID
  base64 -w0 "$f" | put ASC_PRIVATE_KEY_BASE64
fi
fi

echo; echo "On $REPO now:"; gh secret list -R "$REPO" --env release | cut -f1 | sed 's/^/  /'
