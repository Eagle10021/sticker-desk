#!/bin/sh
# Builds the release APK into dist/ (older APKs there are removed) and prints the command that
# publishes it as a GitHub release of the Sticker Desk repository, where the launcher's
# update check looks for tags named launcher-v<version>.
set -eu
cd "$(dirname "$0")/.."
./gradlew --offline -q assembleRelease
name=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts)
file="StickerLauncher-$name.apk"
mkdir -p dist
find dist -name 'StickerLauncher-*.apk' ! -name "$file" -delete
cp app/build/outputs/apk/release/app-release.apk "dist/$file"
echo "Built dist/$file"
echo "Publish with:"
echo "  gh release create launcher-v$name \"$PWD/dist/$file\" -R Eagle10021/sticker-desk --prerelease --title \"Sticker Launcher $name\" --notes \"...\""
