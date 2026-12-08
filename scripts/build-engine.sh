#!/usr/bin/env bash
# Build the Go engine into an Android AAR consumed by :app.
set -euo pipefail

cd "$(dirname "$0")/../engine-go"

: "${ANDROID_HOME:?set ANDROID_HOME to your Android SDK path}"
: "${ANDROID_NDK_HOME:=$ANDROID_HOME/ndk/28.2.13676358}"
export ANDROID_NDK_HOME

if ! command -v gomobile >/dev/null 2>&1; then
  go install golang.org/x/mobile/cmd/gomobile@latest
  go install golang.org/x/mobile/cmd/gobind@latest
  gomobile init
fi

# Dependencies are pinned in go.mod; do not run `go mod tidy` here — it rewrites the
# module graph and makes gomobile's bind step fail with "no exported names".

mkdir -p ../app/libs

# Build both 32-bit (armeabi-v7a) and 64-bit (arm64-v8a): many Android TV / projector
# boxes (e.g. Appotronics B300/D30 on Android 9) are 32-bit-only.
# Keep this comment ABOVE the command: a comment inside a line-continuation breaks it,
# which made `gomobile bind` run with no package argument ("no exported names").
gomobile bind \
  -target="${TARGET:-android/arm,android/arm64}" \
  -androidapi "${ANDROID_API:-26}" \
  -ldflags="-s -w" \
  -o ../app/libs/engine.aar \
  ./mobile

echo "engine.aar written to app/libs/"
