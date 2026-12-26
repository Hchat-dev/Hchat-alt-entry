# Hchat 版本与签名规则

## 软件版本

Hchat 软件版本使用两段式：

```text
主版本.发布序号
```

例如：

```text
6.85 -> 6.86 -> 6.87 -> ...
```

- **已构建版本：6.84**；下一次正式发版版本：**6.85**。
- 每次正式 release 构建把第二段加 1，不重置主版本，不回退，也不要把微信版本（如 8.0.81）拼进软件版本号。
- `versionCode` 与软件版本分开递增，每次正式 release 构建加 1。
- 当前待发版本保存在仓库根目录 `version.properties`：
  ```properties
  versionName=6.85
  versionCode=3263
  ```
- 正式 `:app:assembleRelease` 先使用 `version.properties` 中的当前版本构建，成功复制到 `dist/` 后再自动切换到下一个版本。显式设置 `HCAT_VERSION_NAME` 或 `HCAT_VERSION_CODE` 的临时构建不修改版本文件。
- 已发布的版本号不复用；GitHub Actions 单频道 release 根据最新 tag 继续递增。

## 构建类型与签名

### Bug 测试版

用于真机日常验证，不发布到 Release：

```sh
HCAT_FAST_RELEASE=true ./gradlew :app:assembleRelease
# 或
HCAT_BUGTEST=true ./gradlew :app:assembleRelease
```

- 使用 `app/keystore/。。.jks` 本地测试签名密钥；密码通过 `HCAT_STORE_PASSWORD`、`HCAT_KEY_ALIAS`、`HCAT_KEY_PASSWORD` 环境变量提供。
- 跳过 R8、资源压缩和 lint（快速构建）。
- **不递增版本号和 versionCode**，沿用 `version.properties` 当前值。
- 可以覆盖 `HCAT_APK_NAME` 指定测试 APK 文件名。

### 正式发版

不使用 `HCAT_FAST_RELEASE` / `HCAT_BUGTEST`，直接构建：

```sh
./gradlew :app:assembleRelease
```

- 使用正式发布签名密钥 `app/keystore/Hchat-release.p12`（PKCS12；别名 `。。`）。
- 签名配置从 `app/keystore/release-signing.properties` 读取；该目录和密钥文件已被 `.gitignore` 忽略，**不要提交密钥库或密码**。也可用 `HCAT_RELEASE_SIGNING_FILE` 指向仓库外的签名配置文件。
- 启用完整 R8、资源压缩和 lint。
- 构建成功后自动递增 `version.properties`（6.85 → 6.86）。

## 注意

- Bug 测试包和正式包的签名证书不同；测试包不能覆盖安装到正式包上，正式包也不能覆盖安装到测试包上，切换签名需要先卸载旧包。
- 正式发版的 Release 标题、tag 使用构建时的软件版本，例如 `6.85` / `v6.85`。
- `android-test.yml` 的 `test.<run>` 仅是 CI 测试构建标识，不占用正式软件版本序列。
- 签名密钥和密码只放在本地被忽略的 `app/keystore/` 或环境变量中，禁止进入 Git、PR 描述或公开构建日志。
