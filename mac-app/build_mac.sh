#!/bin/bash
# Builds "Drive Cloud.app" on a Mac.  Run:  bash build_mac.sh
set -e
cd "$(dirname "$0")"

SERVER=../windows-app
WORK=build
APP="dist/Drive Cloud.app"
DMG="dist/DriveCloud-$(uname -m).dmg"

if ! xcode-select -p >/dev/null 2>&1; then
    echo "Apple's Command Line Tools are needed. Run:  xcode-select --install"
    echo "Then run this script again."
    exit 1
fi

echo "1/5  Setting up Python"
python3 -m venv "$WORK/venv"
"$WORK/venv/bin/python3" -m pip install --quiet --upgrade pip
"$WORK/venv/bin/python3" -m pip install --quiet pillow onnxruntime numpy pyinstaller certifi

echo "2/5  Photo model (for sorting and \"dog\" searches)"
mkdir -p "$SERVER/models"
BASE=https://huggingface.co/Xenova/clip-vit-base-patch32/resolve/main
fetch() {  # $1 = file on the server, $2 = name here
    if [ ! -f "$SERVER/models/$2" ]; then
        echo "     downloading $2"
        curl -L --fail --progress-bar -o "$SERVER/models/$2.part" "$BASE/$1"
        mv "$SERVER/models/$2.part" "$SERVER/models/$2"
    fi
}
fetch onnx/vision_model.onnx vision_model.onnx
fetch onnx/text_model_quantized.onnx text_model.onnx
fetch vocab.json vocab.json
fetch merges.txt merges.txt

echo "3/5  Packing the engine, so the app needs no Python on the Mac it runs on"
"$WORK/venv/bin/python3" -m PyInstaller --noconfirm --log-level WARN --onedir --name engine \
    --paths "$PWD/$SERVER" --exclude-module tkinter --exclude-module drivecloud_glass \
    --distpath "$WORK/engine-dist" --workpath "$WORK/pyinstaller" --specpath "$WORK" mac_bridge.py

echo "4/5  Building the app"
rm -rf "$APP"
mkdir -p "$APP/Contents/MacOS" "$APP/Contents/Resources/models"
swiftc -O -parse-as-library -swift-version 5 -target "$(uname -m)-apple-macos13.0" \
    Sources/*.swift -o "$APP/Contents/MacOS/DriveCloud"
cp Info.plist "$APP/Contents/Info.plist"
cp -R "$WORK/engine-dist/engine" "$APP/Contents/Resources/engine"
cp "$SERVER/models/"* "$APP/Contents/Resources/models/"

ICONS=$(mktemp -d)/DriveCloud.iconset
mkdir -p "$ICONS"
for size in 16 32 128 256 512; do
    sips -z $size $size "$SERVER/drivecloud_icon.png" --out "$ICONS/icon_${size}x${size}.png" >/dev/null
    sips -z $((size * 2)) $((size * 2)) "$SERVER/drivecloud_icon.png" --out "$ICONS/icon_${size}x${size}@2x.png" >/dev/null
done
iconutil -c icns "$ICONS" -o "$APP/Contents/Resources/DriveCloud.icns"

echo "5/5  Signing and making the DMG"
codesign --force --deep --sign - "$APP"
rm -rf "$WORK/dmg"
mkdir -p "$WORK/dmg"
cp -R "$APP" "$WORK/dmg/"
ln -s /Applications "$WORK/dmg/Applications"
rm -f "$DMG"
hdiutil create -volname "Drive Cloud" -srcfolder "$WORK/dmg" -ov -format UDZO "$DMG" >/dev/null

echo
echo "Done: $(pwd)/$DMG"
echo "Open it and drag Drive Cloud into Applications."
[ -n "$CI" ] || open dist
