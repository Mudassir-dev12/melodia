#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
ALLOWLIST="$SCRIPT_DIR/upstream_allowlist.txt"

PATTERN='https?://(www\.)?simpmusic\.org|github\.com/maxrave-dev/SimpMusic|api\.github\.com/repos/maxrave-dev|raw\.githubusercontent\.com/maxrave-dev|maxrave\.dev|https?://t\.me/|https?://discord\.gg/|discord\.com/invite|crowdin\.com|weblate|ko-fi\.com|buymeacoffee\.com|patreon\.com|paypal\.me|opencollective\.com|liberapay\.com|f-droid\.org/api|izzyondroid|play\.google\.com/store/apps/details\?id=com\.maxrave|sourceforge\.net/projects/simpmusic|api\.simpmusic\.org|SENTRY_DSN|SENTRY_AUTH_TOKEN|org\.set\("simpmusic"\)'

ALLOW_REGEX=$(grep -v '^#' "$ALLOWLIST" | sed '/^[[:space:]]*$/d' | paste -sd '|' -)

scan_repo() {
  local dir="$1"
  local prefix="$2"
  git -C "$dir" ls-files | while IFS= read -r f; do
    case "${f,,}" in
      *.png|*.jpg|*.jpeg|*.webp|*.gif|*.ico|*.jar|*.apk|*.aab|*.so|*.bin|*.ttf|*.otf|*.woff|*.woff2|*.keystore|*.jks|*.zip|*.mp3|*.ogg|*.wav) continue ;;
    esac
    [ -f "$dir/$f" ] || continue
    grep -inE "$PATTERN" "$dir/$f" 2>/dev/null | while IFS= read -r match; do
      local line="${prefix}${f}:${match}"
      if ! echo "$line" | grep -qE "$ALLOW_REGEX"; then
        echo "$line"
      fi
    done || true
  done
}

VIOLATIONS=$( { scan_repo "$ROOT_DIR" ""; scan_repo "$ROOT_DIR/core" "core/"; } )
if [ -n "$VIOLATIONS" ]; then
  echo "FAIL: Found disallowed upstream references:"
  echo "$VIOLATIONS"
  exit 1
fi

echo "PASS: Zero disallowed upstream links or update channels found across app and core."
