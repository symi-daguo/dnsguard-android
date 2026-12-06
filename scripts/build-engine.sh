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

# Newer gomobile requires x/mobile in the module graph.
go get -tool golang.org/x/mobile/cmd/gobind
go mod tidy

mkdir -p ../app/libs
gomobile bind \
  -target="${TARGET:-android/arm64}" \
  -androidapi "${ANDROID_API:-26}" \
  -ldflags="-s -w" \
  -o ../app/libs/engine.aar \
  ./mobile

echo "engine.aar written to app/libs/"
