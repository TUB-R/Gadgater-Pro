package top.wsdx233.gadgeter.patcher

import net.dongliu.apk.parser.ApkFile
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.FileInputStream

object ApkUtils {
    interface ProgressListener {
        fun onProgress(msg: String, fraction: Float)
    }

    fun unzip(zipFilePath: File, destDirectory: File, listener: ProgressListener) {
        if (!destDirectory.exists()) {
            destDirectory.mkdirs()
        }
        ZipFile(zipFilePath).use { zip ->
            val entries = zip.entries()
            var count = 0
            val total = zip.size()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val entryDestination = File(destDirectory, entry.name)
                if (entry.isDirectory) {
                    entryDestination.mkdirs()
                } else {
                    entryDestination.parentFile?.mkdirs()
                    zip.getInputStream(entry).use { input ->
                        entryDestination.outputStream().use { output ->
                            input.copyTo(output)
                        }
                    }
                }
                count++
                if (count % 100 == 0) {
                    listener.onProgress("Unpacking... $count / $total", count.toFloat() / total.toFloat())
                }
            }
            listener.onProgress("Unpacking complete", 1.0f)
        }
    }

    fun zip(sourceDirectory: File, zipFilePath: File, listener: ProgressListener) {
        // 委托给 ZipAligner：4字节对齐 + .so 16KB页对齐 + .so 强制 STORED
        ZipAligner.zipAligned(sourceDirectory, zipFilePath, listener)
    }

    fun findAppConfig(apkPath: File): AppConfig {
        var applicationName: String? = null
        var mainActivityName: String? = null
        try {
            ApkFile(apkPath).use { apkFile ->
                val manifestXml = apkFile.manifestXml
                val appClassMatch = Regex("""<application[^>]*android:name="([^"]+)"""").find(manifestXml)
                applicationName = appClassMatch?.groupValues?.get(1)

                // 关键：优先定位带 MAIN + LAUNCHER 的入口 Activity（用户点图标真正打开的那个），
                // 找不到才退回"第一个 <activity>"。否则带广告/推送 SDK 的包很容易被注入到
                // 永不加载的组件里，表现为"注入成功但 Frida 连不上"。
                val activityBlock = Regex("""<activity\b[\s\S]*?</activity>|<activity\b[^>]*/>""")
                val launcherBlock = activityBlock.findAll(manifestXml).firstOrNull { block ->
                    block.value.contains("android.intent.category.LAUNCHER") &&
                        block.value.contains("android.intent.action.MAIN")
                }
                val pickedBlock = launcherBlock?.value
                    ?: Regex("""<activity\b[^>]*>""").find(manifestXml)?.value
                mainActivityName = pickedBlock
                    ?.let { Regex("""android:name\s*=\s*"([^"]+)"""").find(it)?.groupValues?.get(1) }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return AppConfig(applicationName, mainActivityName)
    }

    data class AppConfig(val applicationName: String?, val mainActivityName: String?)
}
