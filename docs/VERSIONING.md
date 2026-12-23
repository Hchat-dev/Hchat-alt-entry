# Hchat 版本命名与升级规则

Hchat 软件版本使用两段式：

```text
主版本.发布序号
```

例如：

```text
6.76 -> 6.77 -> 6.78 -> ...
```

- **当前版本：6.77**，下一次 release 构建为 **6.78**。
- 每次正式 release 构建只把第二段加 1，不重置主版本，不回退，也不要把微信版本（如 8.0.81）拼进软件版本号。
- `versionCode` 与软件版本分开递增，每次本地 release 构建加 1。
- 版本号的当前值保存在仓库根目录 `version.properties`：
  ```properties
  versionName=6.77
  versionCode=3255
  ```
- 本地 `:app:assembleRelease` 会先使用 `version.properties` 中的当前版本构建，成功复制到 `dist/` 后再自动切换到下一个版本（例如 6.76 构建后文件变为 6.77）。如果设置了 `HCAT_VERSION_NAME` 或 `HCAT_VERSION_CODE` 做临时覆盖，则不修改 `version.properties`。
- 当前 6.77 构建完成后，`version.properties` 已自动指向下一次构建的 `6.78 / 3256`。
- 提交和 Release 标题、tag 使用构建时的版本号，例如 `6.76` / `v6.76`；下一次为 `6.77` / `v6.77`。
- GitHub Actions `android-single.yml` 的单频道 release 流程使用 `HCAT_SINGLE_VERSION_NAME_BASE=6.77` 作为当前基线；当 tag 中没有更高版本时，第一次生成的 release 为 6.78，之后按已发布 tag 继续递增。
- `android-test.yml` 的 `test.<run>` 仅是测试构建标识，不占用正式软件版本序列。
- 已发布的版本号不复用；如对应 tag/release 已存在，工作流会继续递增直到找到未使用的版本。
