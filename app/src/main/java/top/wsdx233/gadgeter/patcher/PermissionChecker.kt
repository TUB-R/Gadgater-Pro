package top.wsdx233.gadgeter.patcher

import net.dongliu.apk.parser.ApkFile
import java.io.File

// GADGATER-FEATURE: INTERNET permission detection
object PermissionChecker {

    private const val TAG = "GadgeterPerm"

    // 兼容 <uses-permission> 与 <uses-permission-sdk-23>，属性顺序、引号、空格任意
    private val PERM_REGEX =
        Regex("""<uses-permission(?:-sdk-23)?[^>]*?android:name\s*=\s*["']([^"']+)["']""")
    const val INTERNET = "android.permission.INTERNET"

    /**
     * 三层检测，结果取并集：
     *  1) apk-parser 的文本反编译清单 + 正则
     *  2) APK 内 AndroidManifest.xml 二进制 AXML 的字符串池扫描
     *  3) 原始清单文本里直接搜 "android.permission.INTERNET"
     *
     * 之前的实现只走 1)，而部分 APK（Godot / 加固 / AAPT2 特殊布局）
     * 反编译出来的 manifestXml 是空串或不含权限节点，于是被误判成“没有 INTERNET”。
     * 只有 1)、2) 都读不出来时才返回 null。
     */
    fun usesPermissionsOrNull(apkFile: File): List<String>? {
        // 来源 1：apk-parser 的文本反编译（仅作参考；加固包可能整体失败或丢节点）
        val rawXml: String? = try {
            ApkFile(apkFile).use { it.manifestXml }
        } catch (t: Throwable) {
            null
        }
        val fromParser: List<String>? = rawXml?.let { xml ->
            PERM_REGEX.findAll(xml).map { it.groupValues[1] }.distinct().toList()
        }

        // 来源 2：自研二进制 AXML 解析（权威路径，与系统 PackageParser 同理）
        val axml = AxmlManifest.fromApk(apkFile)

        // 两条路都读不出来时才返回 null，交给调用方去读解包目录里的清单
        if (fromParser == null && axml == null) {
            android.util.Log.w(TAG, "perm detect failed: parser & axml both unreadable")
            return null
        }

        val merged = LinkedHashSet<String>()
        fromParser?.let { merged.addAll(it) }
        axml?.permissions?.let { merged.addAll(it) }

        // 来源 3：兜底证据 —— 原始文本 / 字符串池里出现过 INTERNET 即认定已声明
        if (rawXml != null && rawXml.contains(INTERNET)) merged.add(INTERNET)
        if (axml?.hasInternetString == true) merged.add(INTERNET)

        android.util.Log.i(
            TAG,
            "perms: parser=${fromParser?.size ?: -1} axml=${axml?.permissions?.size ?: -1} " +
                "poolInternet=${axml?.hasInternetString} merged=${merged.size} " +
                "hasInternet=${merged.contains(INTERNET)}"
        )
        return merged.toList()
    }

    fun usesPermissions(apkFile: File): List<String> =
        usesPermissionsOrNull(apkFile) ?: emptyList()

    fun hasInternetPermission(apkFile: File): Boolean =
        usesPermissionsOrNull(apkFile)?.contains(INTERNET) ?: false
}
