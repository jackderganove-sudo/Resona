#!/bin/bash
# ONNX Runtime for the AI lyrics sync, from Microsoft's signed NuGet package
# (microsoft/onnxruntime-swift-package-manager is gone from GitHub).
#
# Downloads Microsoft.ML.OnnxRuntime from nuget.org, checks it against the
# pinned SHA-512 (the hash nuget.org's catalog lists for this version) and
# unpacks runtimes/ios/native/onnxruntime.xcframework into
# Vendor/OnnxRuntime/. Nothing else from the package is used.
set -euo pipefail

cd "$(dirname "$0")/.."
VERSION="1.31.1"   # same as Android (com.microsoft.onnxruntime:onnxruntime-android)
SHA512="42f13cf89ca111c71f38bececf59be7125d919877840aeff06db1da026a7d1e685daaaa039254357f1fb84de43e492467ac279bc83420cb0d57472e73b4c6327"
DEST="Vendor/OnnxRuntime"
STAMP="$DEST/onnxruntime.xcframework/.resona-version"

if [ -f "$STAMP" ] && [ "$(cat "$STAMP")" = "$VERSION" ]; then
    echo "ONNX Runtime $VERSION already present."
    exit 0
fi

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
URL="https://api.nuget.org/v3-flatcontainer/microsoft.ml.onnxruntime/$VERSION/microsoft.ml.onnxruntime.$VERSION.nupkg"
echo "Downloading ONNX Runtime $VERSION (NuGet)..."
for attempt in 1 2 3; do
    curl -fsSL --retry 3 -o "$WORK/ort.nupkg" "$URL" && break
    echo "    download failed (attempt $attempt)"
    [ "$attempt" = 3 ] && exit 1
    sleep 10
done

if command -v sha512sum >/dev/null; then
    actual="$(sha512sum "$WORK/ort.nupkg" | cut -d' ' -f1)"
else
    actual="$(shasum -a 512 "$WORK/ort.nupkg" | cut -d' ' -f1)"
fi
if [ "$actual" != "$SHA512" ]; then
    echo "ERROR: ONNX Runtime package hash mismatch ($actual)"
    exit 1
fi

unzip -q "$WORK/ort.nupkg" runtimes/ios/native/onnxruntime.xcframework.zip -d "$WORK"
rm -rf "$DEST/onnxruntime.xcframework"
unzip -q "$WORK/runtimes/ios/native/onnxruntime.xcframework.zip" -d "$DEST"
test -f "$DEST/onnxruntime.xcframework/Info.plist"
echo "$VERSION" > "$STAMP"
echo "ONNX Runtime $VERSION ready in $DEST."
