# 构建指南

## 依赖

- Go 工具链版本：`go.mod` 中 `toolchain go1.27.4`，本机若低于此版本，`go test` 会尝试自动下载；
  需安装 Go 1.27.4（官方最新稳定版，2026-12-06 已安装到 `~/sdk/go1.27.4`，SHA256 已核对）。
  离线环境建议设 `GOPROXY=https://goproxy.cn,direct` 避免 proxy.golang.org 超时。
  全量单测命令：`PATH=$HOME/sdk/go1.27.4/bin:$PATH GOTOOLCHAIN=local GOPROXY=https://goproxy.cn,direct go test ./...`。
  Android 构建使用预编译 AAR，不依赖本地 Go，可直接跑 Gradle。
- JDK 21（AGP 9 要求最低 17）
- Android SDK：`platforms;android-37.2`、`build-tools;37.0.0`、`platform-tools`
- Android NDK `28.2.13676358`
- Go 1.27.4
- Gradle 9.9.3（仓库已带 wrapper）

安装 SDK 组件：

```bash
sdkmanager "platform-tools" "platforms;android-37.2" "build-tools;37.0.0" "ndk;28.2.13676358"
```

## 关于 compileSdk 小版本

Android 17 起引入小版本 API level。Compose 1.13.x 要求 compileSdk ≥ 37.1，
因此本项目使用：

```kotlin
android {
    compileSdk = 37
    compileSdkMinor = 2
}
```

只写 `compileSdk = 37`（即 37.0）会在 `checkDebugAarMetadata` 阶段失败。

## 关于 AGP 9 内置 Kotlin

AGP 9 默认启用内置 Kotlin，**不要**再应用 `org.jetbrains.kotlin.android`，
否则会报 `Cannot add extension with name 'kotlin'`。
本项目只在根 `build.gradle.kts` 的 `buildscript` 里把 KGP 提到 2.5.0：

```kotlin
buildscript {
    dependencies { classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0") }
}
```

Compose Compiler 与 Serialization 插件仍需显式应用，版本与 Kotlin 一致。

## 引擎 AAR

`gomobile` 新版要求 `golang.org/x/mobile` 出现在模块依赖图里。**第一次**接入时执行一次：

```bash
cd engine-go
go get -tool golang.org/x/mobile/cmd/gobind
```

> **不要执行 `go mod tidy`。** 它会重写模块图，之后 `gomobile bind` 会报
> `no exported names in the package "."`，而且很难看出因果关系。依赖版本由 `go.mod` 固定，
> 升级请手动改版本号后 `go mod download`。

日常构建：

```bash
cd engine-go
gomobile bind -target=android/arm64 -androidapi 26 -ldflags="-s -w" -o ../app/libs/engine.aar ./mobile
```

`scripts/build-engine.sh` 已封装上述步骤（并默认同时编 32/64 位）。

Go `int` 会被 gomobile 映射为 Java `long`，Kotlin 侧需 `.toInt()` / `.toLong()` 转换。

## 多架构

默认同时编 `arm64-v8a` 与 `armeabi-v7a`（覆盖 32 位电视盒子 / 激光电视）：

```bash
TARGET="android/arm,android/arm64" ./scripts/build-engine.sh
```

单独验证某一架构时：

```bash
gomobile bind -target=android/arm64 -androidapi 26 -o ../app/libs/engine.aar ./mobile
```

> `gomobile bind` 的多行命令里**不要在续行符后写注释**——注释会截断续行，
> 命令会变成 `gomobile bind`（无参数），同样报 `no exported names`。

## 桌面端验证

```bash
cd engine-go
go run ./cmd/enginecli -listen 127.0.0.1:5353 -rules /path/rules.txt
```

## 网络受限时的构建

`gradlew` 默认从 services.gradle.org 下载发行版。若该地址不可达，可：

- 临时改用本机已安装的 Gradle：`GRADLE_CMD=gradle ./scripts/verify.sh`
- 或把 `gradle/wrapper/gradle-wrapper.properties` 的 `distributionUrl` 换成可信镜像
  （提交回仓库前请改回官方地址）。

`scripts/verify.sh` 支持 `SKIP_AAR=1` 跳过 AAR 重建（AAR 已存在且引擎未改动时）。

国内网络下依赖解析：本项目 `settings.gradle.kts` 已把阿里云镜像放在 Google Maven /
Maven Central 之前，jitpack 置顶（libsu 依赖）。若仍被重置，用
`./gradlew ... --no-daemon --no-configuration-cache` 重试。

## 构建正式版（release）

```bash
export ANDROID_HOME="$HOME/Library/Android/sdk"
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease \
  --no-daemon --no-configuration-cache
```

产物：
- `app/build/outputs/apk/debug/app-debug.apk` → `io.github.dnsguard.debug`（开发版）
- `app/build/outputs/apk/release/app-release.apk` → `io.github.dnsguard`（正式版）

两者包名不同，可在同一设备共存。

### 签名说明

当前 release 构建复用 `~/.android/debug.keystore`（在 `build.gradle.kts` 的 release
块里显式 `signingConfig = signingConfigs.getByName("debug")`），目的是让交付版本与
已安装的 debug 版同签名、便于覆盖验证，且无需在仓库内存放密钥。

**正式上架前必须替换**：生成自有 release keystore，通过 `gradle.properties` 或环境变量
提供 storeFile / storePassword / keyAlias / keyPassword，不要在版本库明文写入密码。
Go 引擎的 JNI 表面由 `proguard-rules.pro` 中 `-keep class mobile.**` 保证 R8 后仍可用。


## APK 分发策略（为何仓库不挂二进制）

本仓库**不提交 APK / engine.aar**：`engine.aar` 是 gomobile 产物（约 4MB 二进制），
入库会带来体积膨胀、不可复现构建与供应链信任问题。分发方式：

- **试用**：GitHub Actions（`CI` workflow）在每次 push 产出 `dnsguard-debug-apk` artifact，
  保留 14 天，供快速验证。
- **正式**：维护者用自有 release keystore 本地 `./gradlew :app:assembleRelease`，
  再把签名 APK 上传到 GitHub Releases。CI 若要自动出正式包，需配置
  `RELEASE_KEYSTORE_BASE64` / `RELEASE_STORE_PASSWORD` / `RELEASE_KEY_ALIAS` / `RELEASE_KEY_PASSWORD`
  四个 repository secrets，勿写入仓库。

## AI Agent 本地接口

源码：`app/src/main/java/io/github/dnsguard/api/AgentApiService.kt`。
默认端口 `18553`，仅绑定 `127.0.0.1`；在「设置 → AI 调试接口」开启并复制 Token。

电脑侧调用：

```bash
adb forward tcp:18553 tcp:18553
TOKEN="<从 App 设置页复制>"
curl -s -H "X-DNSGuard-Token: $TOKEN" http://127.0.0.1:18553/health
```

Token 存于 App 私有 SharedPreferences，24 字节随机值，服务端按请求实时校验；
「更换 Token」即时生效且不会重启服务（避免端口竞态）。任何情况下不要把 Token
提交进版本库或写入公开日志。完整 Agent 使用说明见 `docs/AGENT-SKILL.md`。
