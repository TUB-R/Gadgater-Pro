<div align="center">
  <img src="preview/icon.png" alt="Gadgeter Icon" width="128" height="128" />
  <h1>Gadgeter <sub><i>（TUB-R 分支）</i></sub></h1>
  <p>一款运行在 Android 设备上的自动化 Frida Gadget 注入补丁工具。</p>
</div>

<p align="center">
  <a href="README.md">English</a> | <strong>中文</strong>
</p>

---

**Gadgeter** 是 [wsdx233/Gadgater](https://github.com/wsdx233/Gadgater) 的二次开发分支，
本分支维护在 [TUB-R/Gadgater-Pro](https://github.com/TUB-R/Gadgater-Pro)。

核心思路保持不变：选择一个 APK，Gadgeter 会解包、注入 **Frida Gadget**、在 SMALI 层修补入口、
处理 `AndroidManifest.xml`、重打包、对齐并签名，**全程在设备本地完成**，不需要电脑。

本分支保留了上述流水线，并把其中不可靠的部分重做了一遍。改进重点是
**注入可靠性、Gadget 管理与清单处理**，以及配套的界面。

> 相对上游 `v0.1.2` 的完整差异见 **[CHANGELOG.md](CHANGELOG.md)**。

### 本分支新增什么

- **统一的 Gadget 库** —— 内置库、联网下载、用户导入的 `.so` 全部收进同一个私有库
  （`files/gadget_library/`），通过底部面板选择。按 **版本 + 架构** 精确匹配，
  上一次注入的架构选择不会泄漏到下一次。
- **更强的下载链路** —— 多镜像自动回退（`gh-proxy.org` → `ghproxy.net` → 直连 GitHub），
  版本列表从 GitHub API 动态获取（失败回退内置列表），缓存按版本区分。
- **真正的 INTERNET 权限检测** —— 自研 **二进制 AXML 解析器**（`AxmlManifest`），
  按 `PackageParser` 的方式读字符串池与 `START_ELEMENT` 属性。
  不会再因为文本反编译丢节点，把明明有权限的包判成没权限。
- **两种补权限方式** —— 有低危权限时原地等长替换（零结构风险）；
  清单里一条 `uses-permission` 都没有时（Godot 导出的包很常见），
  **扩展字符串池并插入一条真正的 `<uses-permission>` 节点**。
  绝不牺牲隐私 / 存储 / 定位 / 相机等敏感权限，且一定先询问用户。
- **规范的重打包** —— 4 字节条目对齐、`.so` 16KB 页对齐、`.so` 强制 `STORED`
  （`ZipAligner`），现代设备不会再因对齐问题拒绝安装。
- **双语可在应用内切换** —— `values/` 为中文默认，`values-en/` 英文，
  首次启动引导或设置中通过 AppCompat per-app locale 切换。
- **一些顺手的小事** —— 清除缓存按钮旁实时显示缓存体积；崩溃堆栈写入
  `Android/data/top.wsdx233.gadgeter/files/crash.txt`；处理日志输出完整的已声明权限列表。

### 📱 屏幕截图

![Screenshots](preview/screenshots.png)

### ✨ 功能特点

- **纯设备端处理**：解包、注入、重打包、签名全在 Android 本地完成，无需电脑与 root。
- **灵活的应用选择**：直接提取已安装应用，或通过 SAF 选择本地 APK。
- **架构自动检测**：自动识别目标 ABI，也支持手动指定。
- **Gadget 管理**：内置库、联网下载（多镜像）、本地导入三种来源。
- **自定义配置**：自定义 `.so` 库名与任意 JSON gadget 配置。
- **全自动注入**：在真正的入口点插入 `System.loadLibrary(...)`，
  优先匹配带 `MAIN` + `LAUNCHER` 的 Activity，而不是清单里第一个 `<activity>`。
- **清单处理**：多层级检测 INTERNET，确认后以「原地替换」或「插入节点」补上。
- **重打包与签名**：对齐重打包 + v1/v2/v3 签名（设备端现场生成 RSA-2048 证书）。

### 🛠️ 核心工作流

1. **解包提取**：解析原始 APK 并解压到工作目录。
2. **分析**：定位 Application 类 / 入口 Activity，读取已声明的权限。
3. **询问**：缺少 `INTERNET` 时询问是否补上（替换或插入）。
4. **植入**：把 `libfrida-gadget.so` 放入 `/lib/<abi>/`，并在 SMALI 的 `<clinit>` 注入加载代码。
5. **重打包**：精确清理 `META-INF` 签名条目，对齐打包，native 库 `STORED`。
6. **签名**：v1/v2/v3 签名，并对产物做一次复核。

### 🔨 构建

```bash
# 需要 JDK 17 + Android SDK（compileSdk 36）
./gradlew assembleDebug
```

- `minSdk` 24，`targetSdk` 36。
- 内置 Gadget **仅 `arm64-v8a`**；其他架构请在库面板中联网下载或手动导入。

### ⚠️ 免责声明

本项目仅用于**合法的安全研究、兼容性测试，以及对自己拥有或已获明确授权的应用进行调试**。
请勿用于修改、再分发你无权的软件。使用本项目产生的一切后果与法律责任由使用者自行承担。

### 🙏 致谢

- 上游项目：[wsdx233/Gadgater](https://github.com/wsdx233/Gadgater)
- [Frida](https://frida.re) —— 本工具注入的插桩框架
