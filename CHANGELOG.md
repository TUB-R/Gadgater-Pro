# 更新日志 / Changelog

本仓库是 [Gadgater](https://github.com/wsdx233/Gadgater) 的二次开发分支（**TUB-R fork**），
在保留原始「设备端 Frida Gadget 注入」核心思路的基础上，重做了 Gadget 管理、注入可靠性、
权限处理与界面。以下记录相对上游 `v0.1.2` 的全部差异。

---

## [Unreleased] — 相对上游 v0.1.2

### 新增

**1. Frida Gadget 统一库管理**
- 新增 `GadgetLibrary`：所有可用 gadget 统一存放在应用私有目录 `files/gadget_library/`
  （内置库、下载库、用户导入三者合一，无需任何存储权限）。
- 新增 `GadgetLibraryScreen`：底部弹出式库管理面板，支持选择 / 删除 / 下载入库 /
  通过 SAF 从任意位置导入 `.so`。
- 按 **版本 + 架构** 精确匹配复用（`GadgetLibrary.findExisting`），
  杜绝「上一次注入的架构选择泄漏到下一次」。

**2. Gadget 下载可靠性**
- 多镜像自动回退：`gh-proxy.org` → `ghproxy.net` → 直连 GitHub。
- 版本列表改为从 GitHub Releases API 动态获取，失败时回退到内置 14 个版本列表。
- 缓存文件按 `版本 + 架构` 区分命名，避免不同版本互相覆盖。
- 补上连接/读取超时，镜像失败自动切下一个。

**3. 首次启动引导与应用内语言切换**
- 新增 `OnboardingScreen`（首次运行选择语言）。
- 基于 `androidx.appcompat` 的 per-app locale 实现应用内切换语言。
- 资源结构调整：`values/` 改为中文默认，新增 `values-en/` 英文，移除重复的 `values-zh/`。

**4. INTERNET 权限检测与自动补全**（本轮重点）
- 新增 `AxmlManifest`：**不依赖第三方文本反编译**的二进制 AXML 解析器，
  直接按 `PackageParser` 的方式读字符串池与 `START_ELEMENT` 属性。
- `PermissionChecker` 改为多来源并集：apk-parser 文本层 + 二进制 AXML 层 +
  「字符串池中出现 INTERNET」证据层；任一层读到即认定已声明。
- 新增 `ManifestPatcher`：
  - 低危权限候选表 + 敏感权限黑名单（绝不牺牲隐私 / 存储 / 定位 / 相机等权限）；
  - 有候选时原地等长替换为 `android.permission.INTERNET`（不改动任何偏移）；
  - **没有任何可牺牲权限时，扩展字符串池并插入一条完整的
    `<uses-permission android:name="android.permission.INTERNET"/>` 节点**
    （适用于 Godot 等清单里一条 `uses-permission` 都没有的包）；
  - 插入时复用池中已有的 `name` 字符串，保证 `attributeNameResID == 0x01010003`，
    系统 `PackageParser` 才能正确识别。
- 注入流程中弹窗询问「添加 / 跳过」，由用户决定，不静默改包。

**5. 重打包与对齐**
- 新增 `ZipAligner`：4 字节对齐 + `.so` 16KB 页对齐 + `.so` 强制 STORED，
  `ApkUtils.zip` 统一委托给它。

**6. 界面与诊断**
- 主页右上角清除缓存按钮旁实时显示缓存体积（2 秒刷新，清空后立即归零）。
- 崩溃堆栈落盘到 `Android/data/tub.f.gadget.pro/files/crash.txt`，便于用户自取。
- 处理日志新增完整的「已声明权限」列表，关键节点同时输出到 logcat（TAG: `GadgeterPerm`）。

### 修复

| 问题 | 说明 |
|---|---|
| 处理超大 APK 时 OOM | 上游 `03459e9` 的内存优化延续到本分支 |
| 注入到永不加载的组件 | 入口 Activity 改为优先匹配带 `MAIN` + `LAUNCHER` 的那个，找不到才退回第一个 `<activity>` |
| 签名后 APK 装不上 | 只精确删除 `META-INF` 里的签名条目，不再整目录删除（保留其余元数据） |
| 权限检测误判 | 原实现只有「文本反编译 + 正则」，加固包 / 特殊资源映射会丢节点，导致有权限也判无 |
| 弹窗按返回键卡死 | 通道改为 `BUFFERED`，`onDismissRequest` 回传「跳过」，协程不再永久挂起 |
| 无候选权限时无解 | 由「无法自动添加」改为「插入新声明」，弹窗始终提供「添加」按钮 |
| 编译失败 | `ManifestPatcher.kt` 中被写入的 HTML 实体 `&amp;&amp;`（应为 `&&`）已修正，并全项目清理同类污染 |

### 变更（v0.1.3 起）

- **包名**：`top.wsdx233.gadgeter` → **`tub.f.gadget.pro`**
- **应用名**：`Gadgeter` → **`Gadgater-Pro`**
- 目的：与原版彻底区分，避免用户搜到原版的资源后误用。
  注意新旧包名是两个独立应用，可在同一设备共存，但应用内的库/配置**不会相互迁移**。
- 版本号：`0.1.2 (20260301)` → `0.1.3 (20261128)`

### 变更

- 内置 gadget：`frida-gadget-17.7.3-android-arm.so`(15 MB) → `frida-gadget-17.27.4-android-arm64.so`(38 MB)。
- 主题父类：`android:Theme.Material.Light.NoActionBar` → `Theme.AppCompat.DayNight.NoActionBar`。
- `MainActivity` 由 `ComponentActivity` 改为 `AppCompatActivity`（per-app locale 需要）。
- 移除过期文件 `build_output.txt`；`.gitignore` 增加 `.backup/`、`*.bak`、`*.bak-*`。

### 已知限制

- 内置库仅提供 `arm64-v8a`；其他架构需在库面板中联网下载或手动导入。
- INTERNET 权限插入依赖清单中存在 `<application>` 节点与字符串池中的 `name`，
  极端精简的清单会退化为「无法自动添加」并提示跳过。
