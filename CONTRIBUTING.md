# 贡献指南

感谢关注 DNSGuard。

## 分支与提交

- 仓库只有一条主线 **`master`**，已开启保护（禁止强推、禁止删除）。请在 fork 或临时分支上开发，通过 PR 合入。
- 依赖升级**手动进行**：Dependabot 已关闭（自动升级曾破坏 gomobile 的 bind 步骤）。
- 提交前请确保 `./gradlew :app:testDebugUnitTest` 与 `(cd engine-go && go test ./...)` 通过；
  CI 会在 `master` 与 PR 上跑同样的检查。

## 开始之前

- 项目已发布 1.0.0，但仍在演进。较大的改动请先开 issue 讨论。
- 引擎（Go）与 UI（Kotlin）通过 JSON 契约通信，**改任一侧字段名都要同步另一侧**，
  并更新 `EngineConfigContractTest`。

## 开发流程

1. fork 并克隆，运行 `./scripts/rename-module.sh <你的用户名>` 修正 Go module 路径。
2. 按 [docs/BUILD.md](docs/BUILD.md) 准备 SDK / NDK / Go。
3. 修改代码，**先补测试**：
   - Go：`cd engine-go && go test ./...`
   - Kotlin：`./gradlew :app:testDebugUnitTest`
4. 确认 `go vet ./...` 与 `./gradlew :app:assembleDebug` 无告警。
5. 提交 PR，填写模板，说明验证方式。

## 代码风格

- Go：`gofmt` + `go vet`，导出符号必须有注释。
- Kotlin：官方代码风格（`kotlin.code.style=official`），避免使用已废弃 API。
- 依赖一律使用**最新稳定版**，不引入 alpha/beta/rc。
- 本项目以 **GPL-3.0-or-later** 发布，新依赖必须与 GPLv3 兼容（Apache-2.0 / MIT / BSD / ISC 均可，
  但**不要引入 GPLv2-only、AGPL 或闭源专有组件**）。引入新依赖请在 PR 中注明其许可证。

## 提交信息

使用祈使句，简述「做了什么、为什么」。例如：
`filter: skip rules with unsupported modifiers instead of mis-applying them`

## 许可证与贡献授权（重要）

本项目以 **GPL-3.0-or-later** 发布。提交 PR 即表示你同意：你的贡献以同一许可证
（GPL-3.0-or-later）授权给本项目及所有下游使用者，且你有权这样做（代码为你原创或
其许可证兼容 GPLv3）。请勿提交来自闭源项目或与 GPLv3 不兼容来源的代码。

## AI 辅助声明

本项目初版由 AI 辅助生成，并经人工审阅与真实编译/测试验证。
欢迎同样以 AI 辅助提交贡献，但**贡献者需对代码正确性与许可证合规负责**，
并在 PR 中说明验证方式。
