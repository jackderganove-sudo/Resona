#!/usr/bin/env bash
# Baut die F-Droid-Quelle: lädt die neuesten stabilen APKs aus den GitHub-Releases,
# signiert den Index und legt alles unter fdroid/site/ ab.
# Braucht: gh (GH_TOKEN), fdroidserver, apksigner, fdroid/keystore.p12, FDROID_KEYSTORE_PASS.
set -euo pipefail
cd "$(dirname "$0")"

repo=${GITHUB_REPOSITORY:-jackderganove-sudo/Resona}
keep=${KEEP:-3} # GitHub Pages erlaubt höchstens 1 GB, eine APK hat rund 100 MB
apk=app-gms-mobile-arm64-release.apk
pkg=dev.jackderganove.resona

rm -rf repo tmp site metadata/$pkg/*/changelogs
mkdir -p repo/icons metadata/$pkg/{de,en-US}/changelogs
cp icon.png repo/icons/icon.png

# Nur v1.x.y: keine Testversionen, kein Desktop, kein iPad.
tags=$(for page in 1 2 3; do
  gh api "repos/$repo/releases?per_page=100&page=$page" \
    --jq ".[] | select((.draft or .prerelease) | not) | select(any(.assets[]; .name == \"$apk\")) | .tag_name"
done | grep -E '^v[0-9]+\.[0-9]+\.[0-9]+$' | sort -Vr | awk -v n="$keep" 'NR <= n')
[ -n "$tags" ] || { echo "Keine stabile Version gefunden" >&2; exit 1; }

# Die Versionen kommen erst hier in die App-Beschreibung, F-Droid zeigt sonst keine Neuerungen.
{ cat app.yml; echo; echo "Builds:"; } > metadata/$pkg.yml
newest=

for tag in $tags; do
  echo "Lade $tag"
  file="repo/Resona-${tag#v}.apk"
  curl -fsSL --retry 5 --retry-all-errors -o "$file" \
    "https://github.com/$repo/releases/download/$tag/$apk"
  code=$(python3 - "$file" <<'PY'
import sys
from fdroidserver import common
print(common.get_apk_id(sys.argv[1])[1])
PY
)
  # F-Droid zeigt höchstens 500 Zeichen.
  gh api "repos/$repo/releases/tags/$tag" --jq .body |
    python3 -c 'import sys; t = sys.stdin.read().strip(); print(t if len(t) <= 500 else t[:499].rsplit("\n", 1)[0])' \
    | tee "metadata/$pkg/de/changelogs/$code.txt" > "metadata/$pkg/en-US/changelogs/$code.txt"
  printf '  - versionName: %s\n    versionCode: %s\n    commit: %s\n' "${tag#v}" "$code" "$tag" >> metadata/$pkg.yml
  # Datum des Releases, sonst wäre jede Version bei jedem Bau neu.
  touch -d "$(gh api "repos/$repo/releases/tags/$tag" --jq .published_at)" "$file"
  newest=${newest:-$code}
done

echo "CurrentVersionCode: $newest" >> metadata/$pkg.yml
chmod 600 config.yml keystore.p12
fdroid update --pretty --use-date-from-apk

# Die neueste Version muss mit dem richtigen Schlüssel im Index stehen, sonst nicht veröffentlichen.
python3 - "$pkg" "$(head -1 <<< "$tags")" <<'PY'
import json, sys
pkg, tag = sys.argv[1:]
versions = json.load(open("repo/index-v2.json"))["packages"][pkg]["versions"].values()
names = {v["manifest"]["versionName"] for v in versions}
assert tag.removeprefix("v") in names, f"{tag} fehlt im Index: {names}"
print("Im Index:", ", ".join(sorted(names)))
PY

mkdir -p site/fdroid
mv repo site/fdroid/repo
du -sh site
