package top.wsdx233.gadgeter.patcher

import java.io.File
import java.util.zip.ZipFile

/**
 * 独立于第三方库的 AndroidManifest（AXML）解析器。
 *
 * 为什么不用 apk-parser 的文本反编译？
 * 那一步是「二进制清单 -> 文本 -> 正则匹配」，遇到加固包 / 特殊资源映射时
 * 可能整体失败或丢节点，于是把「有权限」的包误判成「没权限」，
 * 用户就会看到明明能联网的包也弹「缺少网络权限」。
 *
 * 这里直接按 AXML 二进制结构读：字符串池 + START_ELEMENT 属性，
 * 与系统 PackageParser 的做法一致，只认原始数据，不认翻译结果。
 */
object AxmlManifest {

    data class Info(
        /** 字符串池全部内容（按索引） */
        val strings: List<String>,
        /** 所有 <uses-permission>/<uses-permission-sdk-23> 的 android:name */
        val permissions: List<String>,
        /** 字符串池里是否出现过 INTERNET 这个完整字符串（最强的"确实声明了"证据） */
        val hasInternetString: Boolean,
        /** 池是否为 UTF-8 编码 */
        val utf8: Boolean
    )

    fun fromApk(apk: File): Info? = try {
        ZipFile(apk).use { zip ->
            val entry = zip.getEntry("AndroidManifest.xml")
            if (entry == null) null
            else zip.getInputStream(entry).use { parse(it.readBytes()) }
        }
    } catch (t: Throwable) {
        null
    }

    fun fromFile(file: File): Info? = try {
        if (file.exists() && file.length() > 8) parse(file.readBytes()) else null
    } catch (t: Throwable) {
        null
    }

    fun parse(b: ByteArray): Info? {
        if (b.size < 8) return null
        if (u16(b, 0) != 0x0003) return null          // 必须是 RES_XML_TYPE

        var off = u16(b, 2)                           // 跳过根 chunk 头（headerSize）
        var pool: List<String>? = null
        var utf8 = false
        val perms = LinkedHashSet<String>()
        var sawElement = false

        while (off + 8 <= b.size) {
            val type = u16(b, off)
            val headerSize = u16(b, off + 2)
            val chunkSize = u32(b, off + 4)
            if (chunkSize <= 0 || off + chunkSize > b.size) break

            when (type) {
                0x0001 -> {                           // RES_STRING_POOL_TYPE
                    val count = u32(b, off + 8)
                    val flags = u32(b, off + 16)
                    val stringsStart = u32(b, off + 20)
                    utf8 = (flags and 0x100) != 0
                    if (count in 1..200_000 && stringsStart > 0 && headerSize > 0) {
                        val offsetsStart = off + headerSize
                        val dataStart = off + stringsStart
                        val list = ArrayList<String>(count)
                        for (i in 0 until count) {
                            val idxOff = offsetsStart + i * 4
                            if (idxOff + 4 > b.size) { list.add(""); continue }
                            val strOff = dataStart + u32(b, idxOff)
                            list.add(readString(b, strOff, utf8) ?: "")
                        }
                        pool = list
                    }
                }

                0x0102 -> {                           // RES_XML_START_ELEMENT_TYPE
                    val p = pool
                    if (p != null) {
                        // ResXMLTree_node: type(2) hsz(2) size(4) line(4) comment(4) = 16
                        // attrExt: ns(4) name(4) attributeStart(2) attributeSize(2)
                        //          attributeCount(2) idIndex(2) classIndex(2) styleIndex(2)
                        val nameIdx = p.getOrNull(u32(b, off + 20))
                        if (nameIdx == "uses-permission" || nameIdx == "uses-permission-sdk-23") {
                            sawElement = true
                            // attributeStart 是相对 ResXMLTree_attrExt 起点（off+16）的偏移
                            val attrExt = off + 16
                            val attrStart = u16(b, attrExt + 8)
                            val attrSize = u16(b, attrExt + 10)
                            val attrCount = u16(b, attrExt + 12)
                            if (attrSize >= 20) {
                                for (k in 0 until attrCount) {
                                    val a = attrExt + attrStart + k * attrSize
                                    if (a + 20 > b.size) break
                                    val attrName = p.getOrNull(u32(b, a + 4))
                                    if (attrName != "name") continue
                                    val rawVal = u32(b, a + 8)          // -1 表示没有 raw 值
                                    val dataType = b[a + 15].toInt() and 0xFF
                                    val dataVal = u32(b, a + 16)
                                    val value = when {
                                        rawVal >= 0 -> p.getOrNull(rawVal)
                                        dataType == 0x03 -> p.getOrNull(dataVal)   // TYPE_STRING
                                        else -> null
                                    }
                                    if (!value.isNullOrEmpty()) perms.add(value)
                                }
                            }
                        }
                    }
                }
            }
            off += chunkSize
        }

        val strings = pool ?: return null
        val hasInternet = strings.any { it == PermissionChecker.INTERNET } ||
            strings.any { it.contains("permission.INTERNET") }

        // 池读到了，但一条 uses-permission 元素都没解出来：仍返回结果，
        // 让调用方用 hasInternetString 兜底，而不是当成"没有权限"。
        if (!sawElement && perms.isEmpty()) {
            // 保持语义：没找到元素 ≠ 解析失败
        }
        return Info(strings, perms.toList(), hasInternet, utf8)
    }

    // ---------- 二进制读写辅助 ----------

    private fun u16(b: ByteArray, off: Int): Int {
        if (off < 0 || off + 2 > b.size) return 0
        return (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)
    }

    private fun u32(b: ByteArray, off: Int): Int {
        if (off < 0 || off + 4 > b.size) return -1
        return (b[off].toInt() and 0xFF) or
            ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or
            ((b[off + 3].toInt() and 0xFF) shl 24)
    }

    private fun readUtfLen(b: ByteArray, off: Int): Int {
        if (off < 0 || off + 1 >= b.size) return -1
        val first = b[off].toInt() and 0xFF
        return if (first and 0x80 != 0) {
            ((first and 0x7F) shl 8) or (b[off + 1].toInt() and 0xFF)   // 注意是 0xFF
        } else first
    }

    private fun readString(b: ByteArray, off: Int, utf8: Boolean): String? {
        if (off < 0 || off >= b.size) return null
        return try {
            if (utf8) {
                val h1 = if (b[off].toInt() and 0x80 != 0) 2 else 1
                if (off + h1 >= b.size) return null
                val h2 = if (b[off + h1].toInt() and 0x80 != 0) 2 else 1
                val byteLen = readUtfLen(b, off + h1)
                val start = off + h1 + h2
                if (byteLen < 0 || start < 0 || start + byteLen > b.size) return null
                String(b, start, byteLen, Charsets.UTF_8)
            } else {
                var len = u16(b, off)
                var header = 2
                if (len and 0x8000 != 0) {
                    if (off + 4 > b.size) return null
                    len = ((u16(b, off) and 0x7FFF) shl 16) or u16(b, off + 2)
                    header = 4
                }
                val start = off + header
                if (len < 0 || start < 0 || start + len * 2 > b.size) return null
                String(b, start, len * 2, Charsets.UTF_16LE)
            }
        } catch (t: Throwable) {
            null
        }
    }
}
