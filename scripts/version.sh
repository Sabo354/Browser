#!/usr/bin/env bash
# Liest die Version und prüft, ob sie veröffentlicht werden muss. Schreibt name, code und new.
set -euo pipefail
cd "$(dirname "$0")/.."
read_field() { sed -nE "s/^ *$1 = \"?([^\" ]+)\"?.*/\1/p" <<<"$2" | head -1; }
now=$(cat app/build.gradle.kts)
name=$(read_field versionName "$now") code=$(read_field versionCode "$now")
[[ $name =~ ^[0-9]+(\.[0-9]+)+$ && $code =~ ^[0-9]+$ ]] || { echo "Version nicht lesbar: '$name' / '$code'" >&2; exit 1; }
new=true
if git rev-parse -q --verify "refs/tags/v$name" >/dev/null; then
  new=false
else
  for tag in $(git tag -l 'v*'); do
    old=$(read_field versionCode "$(git show "$tag:app/build.gradle.kts")")
    if (( code <= old )); then
      echo "versionCode $code muss höher sein als $old aus $tag, sonst installiert Android das Update nicht." >&2; exit 1
    fi
  done
fi
printf 'name=%s\ncode=%s\nnew=%s\n' "$name" "$code" "$new"
