#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "$0")"

./gradlew :app:assembleDebug
build=app/build/outputs/apk/debug
metadata=$build/output-metadata.json
version=$(jq -er '.elements | if length == 1 then .[0].versionCode else error("Expected one APK") end' "$metadata")
name=$(jq -er '.elements[0].versionName' "$metadata")
source="$build/$(jq -er '.elements[0].outputFile' "$metadata")"
folder="$HOME/Documents/guild-agents-updates"
apk="OMPRemote-$version-debug.apk"
archive="OMPRemote-$version-debug.zip"
manifest="$folder/omp-remote-update.json"

mkdir -p "$folder"
lock="$folder/.omp-remote-update.lock"
mkdir "$lock" || { printf 'Another update publication is in progress.\n' >&2; exit 1; }
trap 'rm -f "$lock/$apk" "$lock/$archive" "$lock/manifest.json"; rmdir "$lock"' EXIT
if [[ -e "$manifest" ]] && (( version <= $(jq -er '.versionCode' "$manifest") )); then
    printf 'versionCode %s is not newer than the published update.\n' "$version" >&2
    exit 1
fi
if [[ -e "$folder/$apk" || -e "$folder/$archive" ]]; then
    printf 'Update artifacts for versionCode %s already exist.\n' "$version" >&2
    exit 1
fi

cp "$source" "$lock/$apk"
sha=$(shasum -a 256 "$lock/$apk" | awk '{print $1}')
size=$(wc -c < "$lock/$apk" | tr -d '[:space:]')
zip -j "$lock/$archive" "$lock/$apk"
unzip -t "$lock/$archive"
jq -n --argjson versionCode "$version" --arg versionName "$name" --arg apk "$apk" \
    --argjson size "$size" --arg sha256 "$sha" '{versionCode:$versionCode,versionName:$versionName,apk:$apk,size:$size,sha256:$sha256}' > "$lock/manifest.json"
ln "$lock/$apk" "$folder/$apk"
ln "$lock/$archive" "$folder/$archive"
mv -f "$lock/manifest.json" "$manifest"
printf 'Available over SSH: %s\nZIP: %s\n' "$folder/$apk" "$folder/$archive"
