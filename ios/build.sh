#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
node ios/prepare.mjs
icons="ios/Generated/Assets.xcassets"
mkdir -p "$icons/AppIcon.appiconset"
sips -z 1024 1024 ios/Generated/icon.png --out "$icons/AppIcon.appiconset/AppIcon.png"
echo '{"info":{"author":"xcode","version":1}}' > "$icons/Contents.json"
echo '{"images":[{"filename":"AppIcon.png","idiom":"universal","platform":"ios","size":"1024x1024"}],"info":{"author":"xcode","version":1}}' > "$icons/AppIcon.appiconset/Contents.json"
cd ios
xcodegen generate --spec project.yml
build="$PWD/build"
mkdir -p "$build"
xcodebuild -project TrainAnalyzer.xcodeproj -scheme TrainAnalyzer -configuration Release \
  -sdk iphoneos -destination 'generic/platform=iOS' -derivedDataPath "$build/Derived" \
  CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO CODE_SIGN_IDENTITY="" \
  CURRENT_PROJECT_VERSION="${GITHUB_RUN_NUMBER:-1}" ARCHS=arm64 build
cd "$build"
rm -rf Payload
mkdir Payload
ditto Derived/Build/Products/Release-iphoneos/TrainAnalyzer.app Payload/TrainAnalyzer.app
app=Payload/TrainAnalyzer.app
widget=$app/PlugIns/DepartureWidget.appex
test -s "$app/Guide.html"
test -x "$app/TrainAnalyzer"
test -x "$widget/DepartureWidget"
test "$(plutil -extract NSExtension.NSExtensionPointIdentifier raw "$widget/Info.plist")" = com.apple.widgetkit-extension
test "$(plutil -extract CFBundleIdentifier raw "$widget/Info.plist")" = "$(plutil -extract CFBundleIdentifier raw "$app/Info.plist")".widget
for binary in "$app/TrainAnalyzer" "$widget/DepartureWidget"; do
  xcrun lipo -verify_arch arm64 "$binary"
done
rm -f Train-Analyzer-iOS.ipa
/usr/bin/zip -qry Train-Analyzer-iOS.ipa Payload
unzip -tq Train-Analyzer-iOS.ipa
shasum -a 256 Train-Analyzer-iOS.ipa | tee SHA256.txt
