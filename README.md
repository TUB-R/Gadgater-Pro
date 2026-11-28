<div align="center">
  <img src="preview/icon.png" alt="Gadgeter Icon" width="128" height="128" />
  <h1>Gadgeter <sub><i>(TUB-R fork)</i></sub></h1>
  <p>An on-device Android APK patching tool for automating Frida Gadget injection.</p>
</div>

<p align="center">
  <strong>English</strong> | <a href="README_CN.md">中文</a>
</p>

---

**Gadgeter** is a fork of [wsdx233/Gadgater](https://github.com/wsdx233/Gadgater), maintained here at
[TUB-R/Gadgater-Pro](https://github.com/TUB-R/Gadgater-Pro).

The core idea is unchanged: pick an APK and Gadgeter will unpack it, inject the **Frida Gadget**,
patch the SMALI entry point, fix up `AndroidManifest.xml`, repackage, align and sign it — all
**directly on the device**, no PC required.

This branch keeps that pipeline and rebuilds the unreliable parts around it. The focus is
**injection reliability, gadget management and manifest handling**, plus a proper UI for both.

> Full list of changes vs. upstream `v0.1.2`: see **[CHANGELOG.md](CHANGELOG.md)**.

### What this fork adds

- **Unified gadget library** — built-in, downloaded and user-imported `.so` files all live in one
  private library (`files/gadget_library/`), selectable from a bottom sheet. Exact
  *version + ABI* matching means a previous run's architecture choice can never leak into the next.
- **Resilient downloads** — automatic mirror fallback (`gh-proxy.org` → `ghproxy.net` → GitHub),
  release list pulled from the GitHub API with a built-in fallback list, per-version cache names.
- **Real INTERNET permission detection** — a self-contained **binary AXML parser**
  (`AxmlManifest`) reads the manifest the same way `PackageParser` does: string pool +
  `START_ELEMENT` attributes. No more "this app clearly has INTERNET but Gadgeter says it doesn't"
  caused by a text decompiler dropping nodes.
- **Two ways to add INTERNET** — replace a low-risk permission in place (zero structural risk),
  or, when the manifest has no `uses-permission` at all (common with Godot exports),
  **extend the string pool and insert a real `<uses-permission>` node**. Never sacrifices
  privacy / storage / location / camera permissions. Always asks the user first.
- **Proper repackaging** — 4-byte entry alignment, 16 KB page alignment and forced `STORED`
  for `.so` files (`ZipAligner`), so modern devices accept the output.
- **Both locales, switchable in-app** — `values/` is Chinese by default, `values-en/` English,
  switchable via AppCompat per-app locale on first-run onboarding or later.
- **Small quality-of-life things** — live cache size next to the clear-cache button, crash
  stack traces written to `Android/data/top.wsdx233.gadgeter/files/crash.txt`, and a full
  "declared permissions" line in the processing log.

### Screenshots

![Screenshots](preview/screenshots.png)

### Features

- **On-device processing** — unpack, patch, repackage and sign without a PC or root.
- **Flexible app selection** — extract an installed app, or pick a local APK via SAF.
- **Architecture auto-detection** — detects the target ABIs, with manual override.
- **Gadget management** — built-in gadget, online download (multi-mirror), or local import.
- **Custom configuration** — custom `.so` name and arbitrary JSON gadget config.
- **Automated injection** — inserts `System.loadLibrary(...)` at the real entry point,
  preferring the `MAIN` + `LAUNCHER` activity instead of the first `<activity>` in the manifest.
- **Manifest handling** — INTERNET detected on multiple levels and added via in-place replace
  or node insertion, only after the user confirms.
- **Repackage & sign** — aligned repack plus v1/v2/v3 signing with an on-device generated
  RSA-2048 certificate.

### How it works

1. **Unpack** — extract the APK into a working directory.
2. **Analyze** — locate the Application class / launcher activity, read declared permissions.
3. **Ask** — if `INTERNET` is missing, offer to add it (replace or insert).
4. **Inject** — drop `libfrida-gadget.so` into `/lib/<abi>/` and patch the SMALI `<clinit>`.
5. **Repack** — precise `META-INF` cleanup, aligned zip, `STORED` for native libs.
6. **Sign** — v1/v2/v3 signing, then a final verification pass on the output.

### Build

```bash
# JDK 17 + Android SDK (compileSdk 36) required
./gradlew assembleDebug
```

- `minSdk` 24, `targetSdk` 36.
- The bundled gadget is **`arm64-v8a` only**; other ABIs can be downloaded or imported at runtime.

### Disclaimer

Gadgeter is intended for **legitimate security research, interoperability testing and debugging
of applications you own or are explicitly authorized to analyze**. Do not use it to modify or
redistribute software you have no rights to. You are responsible for complying with the laws and
the terms of service that apply to you.

### Credits

- Upstream project: [wsdx233/Gadgater](https://github.com/wsdx233/Gadgater)
- [Frida](https://frida.re) — the instrumentation toolkit this tool injects
