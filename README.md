# 2FAS Android Sync Expansion

这是一个不 fork `twofas/2fas-android` 的个人构建仓库。它通过 GitHub Actions 拉取上游最新稳定版，注入 WebDAV 与 S3 兼容存储同步能力，然后构建可安装的 release APK。

上游代码只被少量锚点修改；新增功能集中在独立模块 `feature/syncx` 中。

## 工作原理

2FAS 的同步引擎实际依赖 `GoogleDrive` 接口：

```text
CloudSync
  -> BackupRepository
    -> GoogleDrive
```

本仓库注入一个 `RoutedGoogleDrive`：

```text
RoutedGoogleDrive
  ├── Google Drive（Google Drive 同步启用时）
  ├── WebDAV（所有已启用的扩展提供方）
  └── S3 兼容存储（所有已启用的扩展提供方）
```

备份内容、加密方式、冲突合并、WorkManager 自动同步仍全部复用上游逻辑。一次同步成功后会同时写入所有已启用的目标，各提供方共享同一份备份内容。远端文件继续使用：

```text
2fas-backup-v4.json
```

Google Drive、WebDAV 与 S3 的启用开关互相独立，可以同时开启；停用其中一个不会关闭另外两个。账号前缀只用于标记当前主提供方：

```text
WebDAV · dav.example.com/2fas/2fas-backup-v4.json
S3 · bucket/2fas/2fas-backup-v4.json
```

## 仓库结构

```text
.github/workflows/build.yml   GitHub Actions 构建与发布
ci/google-services.json        本地/CI 可构建的占位 Firebase 配置
feature/syncx/                 新增 WebDAV/S3 模块
lsposed/                       独立 LSPosed 模块工程（syncxhook）
i18n/syncx.json                19 种语言的字符串源
scripts/inject.mjs             锚点注入脚本
local/                         本地签名材料，不提交
```

当前源码路径：

```text
feature/syncx/src/main/java/com/twofasapp/feature/syncx/
```

## 本地环境

上游当前版本要求：

- JDK 17
- Gradle 9.6.1
- Python 3.12+（注入脚本）
- Android SDK Platform `37.0`
- Android SDK Build Tools `37.0.0`

如果已安装 Gradle 9.6.1，可直接使用：

```bash
D:/SoftwarePortable/Gradle/gradle-9.6.1/bin/gradle.bat --version
```

安装 Android 37 组件：

```bash
sdkmanager --install "platforms;android-37.0" "build-tools;37.0.0"
```

## 本地签名

创建 `local/`：

```bash
mkdir -p local

keytool -genkeypair -v \
  -keystore local/release_upload.jks \
  -alias syncx \
  -keyalg RSA \
  -keysize 4096 \
  -validity 10000 \
  -storepass '替换为你的密码' \
  -keypass '替换为你的密码' \
  -dname 'CN=2FAS SyncX, OU=Personal, O=Personal, L=Unknown, ST=Unknown, C=CN'
```

创建 `local/config.properties`：

```properties
releaseUpload.storePassword=替换为你的密码
releaseUpload.keyAlias=syncx
releaseUpload.keyPassword=替换为你的密码
```

`local/` 已在 `.gitignore` 中忽略。不要把密钥或密码提交到仓库。

如果想保留可用的 Firebase 推送或 Crashlytics，可把你自己 Firebase 项目生成的配置放到：

```text
local/google-services.json
```

否则注入脚本会使用 `ci/google-services.json` 占位配置。占位配置能保证构建通过，但不会让 FCM 推送和 Crashlytics 真正工作。

## 本地构建

拉取上游稳定标签并注入：

```bash
mkdir -p .work
git clone --depth 1 --branch 6.1.0 https://github.com/twofas/2fas-android.git .work/upstream
python scripts/inject.py .work/upstream
```

构建 release APK：

```bash
D:/SoftwarePortable/Gradle/gradle-9.6.1/bin/gradle.bat \
  -p .work/upstream \
  :app:assembleRelease \
  --no-daemon
```

如需验证 SigV4 与配置逻辑，可单独运行测试：

```bash
D:/SoftwarePortable/Gradle/gradle-9.6.1/bin/gradle.bat \
  -p .work/upstream \
  :feature:syncx:testDebugUnitTest \
  --no-daemon
```

APK 输出位置：

```text
.work/upstream/app/build/outputs/apk/release/
```

也可以直接使用上游 Gradle Wrapper，但首次会下载 Gradle 9.6.1：

```bash
cd .work/upstream
./gradlew :app:assembleRelease --no-daemon
```

也可以单独运行测试：

```bash
./gradlew :feature:syncx:testDebugUnitTest --no-daemon
```

如果本机需要代理，可在注入后的 `.work/upstream/gradle.properties` 末尾临时添加：

```properties
systemProp.http.proxyHost=127.0.0.1
systemProp.http.proxyPort=10809
systemProp.https.proxyHost=127.0.0.1
systemProp.https.proxyPort=10809
systemProp.socksProxyHost=127.0.0.1
systemProp.socksProxyPort=10809
```

添加后执行 `gradle --stop`，再重新构建。

## GitHub Actions

1. 在 GitHub 新建仓库并推送本仓库。
2. 配置 Secrets：
   - `SIGNING_KEYSTORE_BASE64`
   - `SIGNING_STORE_PASSWORD`
   - `SIGNING_KEY_ALIAS`
   - `SIGNING_KEY_PASSWORD`
   - 可选：`GOOGLE_SERVICES_JSON`

生成 keystore base64：

```bash
base64 -w0 local/release_upload.jks > local/release_upload.b64
```

把 `release_upload.b64` 的内容填入 `SIGNING_KEYSTORE_BASE64`。

工作流触发方式：

- 每天定时检查上游最新稳定 Tag。
- 工作流执行 syncx 的 `:app:assembleRelease` 与 lsposed 模块的 `:app:assembleRelease`，不运行单元测试。
- 手动运行，可指定 `upstream_ref`：
  - 留空：最新稳定 Tag
  - `develop`：上游开发分支
  - `6.1.0`：指定 Tag
  - 完整 commit SHA：指定提交
- 推送到 `main` 时执行构建，但不发布 Release。

如果同一上游版本与同一扩展提交已经发布过，定时任务会跳过重复构建。

每次构建会同时产出两个 APK：

- `2FAS-SyncX-*.apk`：应用 ID `com.twofasapp.syncx`，可与官方 2FAS 共存。
- `2FAS-SyncXHook-*.apk`：应用 ID `com.twofasapp.syncxhook`，LSPosed 模块，把同样的同步扩展注入官方 `com.twofasapp`。

两个 APK 共用同一套签名 Secrets，模块工程从 `lsposed/config/` 读取签名材料（CI 构建时写入，本地构建见下文）。

## LSPosed 模块（SyncXHook）

### 定位

`lsposed/` 是独立的 Gradle 工程，产出 LSPosed 模块 `com.twofasapp.syncxhook`。它不改动官方 APK，而是在运行时通过 Hook 把 `feature/syncx` 的 WebDAV/S3 同步能力注入到官方 `com.twofasapp`（Play 版 6.1.0）。官方包与 Play 商店安装完全不受影响，模块停用即回到原始行为。

### 原理

```text
官方 com.twofasapp（Play 版 6.1.0，类名未混淆）
  │  LSPosed 加载
  ├─ 数据层 Hook（DI/仓库层，全部为非 Compose 代码）
  │    Modules.provide()            追加 syncx Koin 模块
  │    CloudModule.provide()        替换为路由版 GoogleDrive（RoutedGoogleDrive）
  │    BackupRepositoryImpl         同步状态/账号/远端密钥读写协调
  │    WipeGoogleDriveWork          清除远端密钥时改走扩展路径
  │    App.onCreate                 捕获 context、启动状态协调器
  └─ UI 入口注入（官方备份页）
       备份页「其他同步方式」区域注入 WebDAV 同步 / S3 同步 / 同步设置
```

Hook 的全部挂载点位于 DI/数据层，均为普通方法；备份页入口通过 Hook 官方 `OptionHeader` 组合函数注入。配置存储由模块 App 持有（`EncryptedSharedPreferences`），宿主进程经 `ContentProvider`（authority `com.twofasapp.syncxhook.config`）读写，模块 App 通过显式广播向宿主下发「立即同步」等命令。宿主进程内不持久化任何扩展配置，卸载模块即彻底还原。

### 目录结构

```text
lsposed/
├── app/           Hook 入口 + 配置/同步设置界面 + ContentProvider
├── syncx-core/    feature/syncx 数据层的独立副本（public 可见性）
└── hoststubs/     上游同名同包同签名桩类（compileOnly，父优先类加载下宿主进程命中官方实现）
```

### 本地构建

前置条件与主工程一致（JDK 17、Android SDK 37）。用模块工程自带的 wrapper 构建：

```bash
cd lsposed
./gradlew :app:assembleDebug --no-daemon
```

Debug APK 输出：`lsposed/app/build/outputs/apk/debug/`。构建 Release 需要签名材料，复制 `local/` 的签名到 `lsposed/config/`（该目录已被 gitignore）：

```bash
cp local/release_upload.jks lsposed/config/
cp local/config.properties lsposed/config/
cd lsposed
./gradlew :app:assembleRelease --no-daemon
```

`config.properties` 中可省略 `releaseUpload.storeFile`，默认使用同目录的 `release_upload.jks`。

### 安装与启用

1. 安装模块 APK（应用 ID `com.twofasapp.syncxhook`，图标与官方 2FAS 无关的独立应用）。
2. 打开 LSPosed 管理器 → 模块 → 启用 SyncXHook，作用域勾选 `com.twofasapp`（系统框架不需要）。
3. 重启手机或软重启使模块生效。
4. 打开官方 2FAS，备份页应出现「其他同步方式 → WebDAV 同步 / S3 同步 / 同步设置」。

配置入口就在官方 App 内：备份页「其他同步方式」下的 WebDAV 同步 / S3 同步 / 同步设置，点击后直接在全屏界面里编辑配置、测试连接、启用或停用、触发立即同步，全程留在 `com.twofasapp` 进程内，不跳转模块 App。模块 App 自身的页面保留，作为同一套配置的独立入口。

### 适用范围与限制

- Hook 挂载点按上游 `6.1.0`（versionCode `5000041`）的类名/方法名/字段名定位；官方 Play 版该类名未混淆，但上游若在后续版本重构这些符号，模块会静默失配，需要跟进适配。
- 模块 App 与宿主通过 ContentProvider 共享配置，跨进程数据以宿主进程内存协调器为准，不写宿主私有目录。
- Google Drive 同步不受影响，与 WebDAV/S3 互不干扰；扩展功能行为与 `com.twofasapp.syncx` 版本一致（含 `2fas-backup-v4.json` 文件名、账号前缀、快照与恢复逻辑）。

## 使用方式

备份页的“其他同步方式”区域会显示：

- **WebDAV 同步**
- **S3 同步**
- **同步设置**

点击 WebDAV 或 S3 入口会直接进入对应提供方的配置页。提供方配置通过“WebDAV 设置”或“S3 设置”条目打开弹窗编辑，弹窗底部提供“取消 / 测试连接 / 保存”，测试与保存互不替代。新增的“同步设置”是扩展同步自己的页面，用于管理备份密码和查看 WebDAV、S3 各自的启用状态与最近同步时间，不提供删除备份入口；Google Drive 区域原有的“同步设置”保持不变。

WebDAV/S3 配置页的状态区下方提供“立即备份”和“云端文件管理”：

- **立即备份**：以当前本地令牌生成一份额外快照，文件名为 `2fas-backup-v4_YYYYMMDD_HHmmss.json`，自动同步仍继续使用 `2fas-backup-v4.json`。
- **云端文件管理**：列出当前 WebDAV 目录或 S3 前缀下匹配 `2fas-backup-v4*.json` 的文件，显示修改时间与大小；说明和刷新按钮固定，文件列表独立滚动；当前同步文件禁止删除，时间戳快照可删除。
- **恢复**：点击文件并确认后，完全按该快照覆盖本地令牌，同时把快照内容写回 `2fas-backup-v4.json`，避免下一次自动同步把刚恢复掉的令牌带回来。本地多出的令牌会被永久删除。
- **结果提示**：备份、恢复和删除结果使用页面底部 Snackbar；测试连接结果直接显示在配置弹窗底部按钮上方，不再弹独立结果框，也不会被弹窗遮挡。
- **密码与加密**：设置密码后，当前进程内会保留该密码供首次连接、立即备份和启用其他提供方复用；远端已知是密文但本地既无密码也无密钥时，立即备份会报错而不是写出明文 JSON。

备份和文件管理使用已保存的配置，不要求当前已启用或连接测试成功。Google Drive 的同步设置与逻辑不受影响。

## 上游锚点

注入脚本只修改这些位置：

- `settings.gradle.kts`：包含 `:feature:syncx`
- `app/build.gradle.kts`：包名与模块依赖
- `app/src/main/java/com/twofasapp/di/Modules.kt`：注册 Koin 模块
- `data/cloud/src/main/java/com/twofasapp/data/cloud/di/CloudModule.kt`：给原 Google Drive 实现加限定符
- `core/android/src/main/java/com/twofasapp/android/navigation/Screen.kt`：新增 WebDAV/S3 配置页与独立同步设置页路由
- `app/src/main/java/com/twofasapp/ui/main/MainNavDisplay.kt`：挂载两个新增页面
- `feature/backup/src/main/java/com/twofasapp/feature/backup/ui/backup/BackupScreen.kt`：新增“其他同步方式”入口

上游如果重构这些文件，脚本会明确失败，不会静默生成半成品。

## 多语言

上游支持 19 种语言。本扩展的字符串集中在 `i18n/syncx.json`，由 `scripts/inject.py` 生成到：

- `feature/syncx/src/main/res/values*/syncx_strings.xml`
- `feature/backup/src/main/res/values*/syncx_strings.xml`

生成器会校验：

- 所有语言 key 完整
- `%1$s` 占位符一致
- Android 字符串特殊字符转义

扩展同步使用独立的“同步设置”页面，只展示扩展自己的密码与同步状态，不覆盖 Google Drive 区域原有的同步设置文案。

## 已知限制

- 自签名构建通常无法通过 2FAS 官方 Google Drive OAuth 校验；Google Drive 是否可用取决于你是否注册了自己的 OAuth 客户端与签名 SHA-1。
- 占位 `google-services.json` 下，Firebase 推送与 Crashlytics 不会正常工作。
- WebDAV/S3 默认开启 HTTPS；地址栏的 `http://`/`https://` 与 HTTPS 开关双向联动，关闭开关后才允许 HTTP 明文端点，请只在可信网络使用。
- 为支持关闭 HTTPS 后的 HTTP 端点，注入后的 App 启用了允许明文流量的网络安全配置。
- 不支持自签名证书绕过；请配置受信任证书。
- 当前应用 ID 为 `com.twofasapp.syncx`，可与官方 2FAS 共存，但不能直接覆盖官方包。
