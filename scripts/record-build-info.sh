#!/usr/bin/env bash
set -euo pipefail

version="${1:?version}"
code="${2:?version code}"
apk="${3:?apk path}"

root="$(git rev-parse --show-toplevel)"
file="$root/docs/build-info.md"
branch="$(git rev-parse --abbrev-ref HEAD)"
commit="$(git rev-parse --short HEAD)"
sha="$(shasum -a 256 "$apk" | awk '{print $1}')"
entry="## $version ($code)

- Date: $(date '+%Y-%m-%d %H:%M %Z')
- Branch: $branch
- Commit: $commit
- APK: $apk
- SHA-256: $sha
"

mkdir -p "$(dirname "$file")"
if [ -f "$file" ]; then
  body="$(tail -n +2 "$file" | sed '/^$/d' | tail -n +1)"
  # Keep the existing entries below the new one; the file starts with '# Build info'.
  existing="$(tail -n +3 "$file" 2>/dev/null || true)"
  printf '# Build info\n\n%s\n%s\n' "$entry" "$existing" > "$file"
else
  printf '# Build info\n\n%s\n' "$entry" > "$file"
fi
