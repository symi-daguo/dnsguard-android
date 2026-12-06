## 改动说明

<!-- 做了什么，为什么 -->

## 关联 issue

<!-- Closes #123 -->

## 验证方式

- [ ] `cd engine-go && go test ./...`
- [ ] `go vet ./...` 无告警
- [ ] `./gradlew :app:testDebugUnitTest`
- [ ] `./gradlew :app:assembleDebug` 无 deprecation 告警
- [ ] 如涉及真机行为（VPN / nftables / 保活），已在真机验证并说明机型与 Android 版本

## 契约与合规

- [ ] 若改动 Kotlin↔Go JSON 字段，两侧与契约测试已同步
- [ ] 未引入 GPL 组件；新增依赖为最新稳定版
- [ ] 已更新 CHANGELOG.md
