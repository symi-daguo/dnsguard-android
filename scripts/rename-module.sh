#!/usr/bin/env bash
# Replace the placeholder Go module path and Android applicationId with yours.
# Usage: ./scripts/rename-module.sh <github-user-or-org> [repo-name]
set -euo pipefail

USER_OR_ORG="${1:?usage: rename-module.sh <github-user-or-org> [repo-name]}"
REPO="${2:-dnsguard-android}"
OLD="github.com/symi-daguo/dnsguard-android"
NEW="github.com/${USER_OR_ORG}/${REPO}"

cd "$(dirname "$0")/.."

grep -rl "$OLD" engine-go --include='*.go' --include='go.mod' | while read -r f; do
  sed -i "s|${OLD}|${NEW}|g" "$f"
done

sed -i "s|symi-daguo/dnsguard-android|${USER_OR_ORG}/${REPO}|g" .github/ISSUE_TEMPLATE/config.yml

echo "Go module path is now ${NEW}/engine-go"
echo "如需同时修改 Android applicationId / namespace，请编辑 app/build.gradle.kts 与源码包名。"
