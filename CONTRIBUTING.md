# 贡献指南

感谢你考虑为 ACE TV 做贡献。本项目以 [AGPL-3.0](LICENSE) 发布，欢迎 issue、文档与代码贡献。

## 行为准则

- 友善、就事论事。技术分歧讲证据，不和人身挂钩。
- 尊重上游 TVBox 生态与各第三方组件的许可证，不移除任何版权与许可声明。
- 不提交任何形式的成人内容源、盗版分发渠道或规避授权的改动。

## 先确认是不是重复

提 issue 前先搜一下已有的 issue 与 `CHANGELOG.md`。报 bug 请附：设备型号、Android 版本、ACE TV 版本、复现步骤，以及 logcat（播放类问题尤其需要）或本机 `filesDir/crash/` 下的堆栈日志。

## 本地构建

```bash
# JDK 17 必需
export JAVA_HOME="$(/usr/libexec/java_home -v 17)"   # macOS
# Linux: export JAVA_HOME=/path/to/jdk-17

./gradlew assembleUniversalGenericNormalRelease
```

`universal` 为通用包（arm64-v8a + armeabi-v7a），电视与手机通吃。单架构构建见 `deploy.sh` 头部说明。

## 代码约定

- **换行符 LF**：仓库根 `.gitattributes` 已统一，提交前别把 CRLF 带进来。
- **Android API 21+**：不要用高于 API 21 的 API，除非有版本判断兜底。
- **不要往 `ConcurrentHashMap` 放 null**：外部入参（UA / headers 等）一律先判空，null 用 remove 而非 put。这类问题曾导致全量崩溃。
- **主线程只做轻量工作**：网络、文件、`/proc` 读取、大循环都放后台线程，避免卡播放。
- **动到播放/预取链路请补单测**：`app/src/test/` 下有纯逻辑测试，跑 `./gradlew testUniversalGenericNormalReleaseUnitTest`。

## 提交与 PR

- 一个 PR 只做一件事，标题写清楚改了什么。
- commit message 用祈使句，例如 `fix: 修复直播换台时缓存串代`。
- 涉及内置配置、直播源、隐私与统计行为的改动，请在 PR 描述里说明动机与影响面。
- 发布签名材料（keystore、密码）绝不提交进仓库，只通过环境变量或本地属性注入。

## 许可证

贡献即表示你同意自己的贡献以 AGPL-3.0 授权，与本项目一致。
