#!/usr/bin/env bash
# Full local verification: Go tests + vet + Android cross-compile + APK + unit tests.
set -euo pipefail
cd "$(dirname "$0")/.."

(cd engine-go && go vet ./... && go test ./... && CGO_ENABLED=0 GOOS=android GOARCH=arm64 go build ./...)
if [ "${SKIP_AAR:-0}" != "1" ]; then ./scripts/build-engine.sh; fi
"${GRADLE_CMD:-./gradlew}" :app:testDebugUnitTest :app:assembleDebug --console=plain
echo "ALL CHECKS PASSED"
