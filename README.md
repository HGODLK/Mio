# Mio

自用的 Android Agent 工作台，支持手机和平板，Kotlin + Jetpack Compose。

基于 [ccch1mneyyy/dsh-go](https://github.com/ccch1mneyyy/dsh-go)（AGPL-3.0，提交 `5f65097`）二次开发，不是上游官方应用，未使用其名称、Logo 或吉祥物美术资产。

## 构建

```powershell
.\gradlew.bat :app:assembleDebug        # 调试包，MuMu 加 -PdeskoneRuntimeAbi=x86_64
.\gradlew.bat :app:assembleRelease      # 正式包
.\gradlew.bat :app:testDebugUnitTest    # 单元测试
```

- 需要先在 x86_64 Linux 上生成运行时：`bash runtime/build-runtime.sh arm64-v8a`，见 [runtime/README.md](runtime/README.md)。
- 正式签名读取根目录的 `keystore.properties`（不入库，字段 `storeFile`、`storePassword`、`keyAlias`、`keyPassword`），缺失时只产出未签名包。

## 其他

- 设计决定：[docs/DECISIONS.md](docs/DECISIONS.md)
- 上游代码对应：[UPSTREAM.md](UPSTREAM.md)
- 第三方声明：[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)

许可：[AGPL-3.0](LICENSE)
