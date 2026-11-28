package top.wsdx233.gadgeter.patcher

import java.io.File

// GADGATER-FEATURE: 原地替换二进制 AXML 字符串池中的低危权限 -> INTERNET
// 不改变 chunk 大小 / 偏移 / 文件长度，AXML 结构保持合法。
object ManifestPatcher {

    private const val TARGET = "android.permission.INTERNET"

    // 可牺牲的低危权限（字符串长度 >= TARGET.length 才能原地替换）
    // 按“危害程度”从低到高排列，pickSacrifice 取第一个命中
    private val SACRIFICE_CANDIDATES = listOf(
        "android.permission.WAKE_LOCK",                 // 32
        "android.permission.RECEIVE_BOOT_COMPLETED",    // 41
        "android.permission.SET_WALLPAPER",             // 32
        "android.permission.FLASHLIGHT",                // 41
        "android.permission.BLUETOOTH",                 // 28
        "android.permission.CHANGE_WIFI_STATE",         // 36
        "android.permission.ACCESS_WIFI_STATE",         // 36
        "android.permission.POST_NOTIFICATIONS",        // 37
    )

    /** 绝不牺牲的权限（隐私 / 授权 / 存储 / 联网相关） */
    private val NEVER_SACRIFICE = setOf(
        TARGET,
        "android.permission.ACCESS_NETWORK_STATE",
        "android.permission.ACCESS_FINE_LOCATION",
        "android.permission.ACCESS_COARSE_LOCATION",
        "android.permission.ACCESS_BACKGROUND_LOCATION",
        "android.permission.CAMERA",
        "android.permission.RECORD_AUDIO",
        "android.permission.READ_CONTACTS",
        "android.permission.WRITE_CONTACTS",
        "android.permission.READ_SMS",
        "android.permission.SEND_SMS",
        "android.permission.RECEIVE_SMS",
        "android.permission.READ_CALL_LOG",
        "android.permission.WRITE_CALL_LOG",
        "android.permission.CALL_PHONE",
        "android.permission.READ_PHONE_NUMBERS",
        "android.permission.READ_PHONE_STATE",
        "android.permission.READ_EXTERNAL_STORAGE",
        "android.permission.WRITE_EXTERNAL_STORAGE",
        "android.permission.MANAGE_EXTERNAL_STORAGE",
        "android.permission.READ_CALENDAR",
        "android.permission.WRITE_CALENDAR",
        "android.permission.BODY_SENSORS",
        "android.permission.GET_ACCOUNTS",
        "android.permission.REQUEST_INSTALL_PACKAGES",
        "android.permission.QUERY_ALL_PACKAGES",
        "android.permission.SYSTEM_ALERT_WINDOW",
    )

    /**
     * 先按人工排序的低危候选挑一个；都没有时退化为
     * “任何长度足够、且不在敏感名单里的权限”，按长度升序（尽量少浪费池空间）。
     * 这样只要目标 APK 里还有一条可牺牲权限，就一定会给出“添加”按钮。
     */
    fun pickSacrifice(presentPermissions: List<String>): String? {
        val curated = SACRIFICE_CANDIDATES.firstOrNull { cand ->
            cand.length >= TARGET.length && presentPermissions.contains(cand)
        }
        if (curated != null) return curated

        return presentPermissions.asSequence()
            .filter { it.startsWith("android.permission.") }
            .filter { it.length >= TARGET.length }
            .filter { it !in NEVER_SACRIFICE }
            .sortedBy { it.length }
            .firstOrNull()
    }

    /** 直接读解包后的二进制 AXML，列出其中所有权限字符串（兜底检测用）。 */
    fun listPermissions(manifestFile: File): List<String> {
        val info = AxmlManifest.fromFile(manifestFile) ?: return emptyList()
        return if (info.permissions.isNotEmpty()) info.permissions
        else info.strings.filter { it.startsWith("android.permission.") }.distinct()
    }

    /**
     * 直接从 APK（不动磁盘上的解包目录）读取 AndroidManifest.xml 的权限，
     * 完全读不出来时返回 null。解析器统一走 AxmlManifest（二进制级），
     * 不再依赖 apk-parser 的文本反编译结果。
     */
    fun listPermissionsFromApk(apkFile: File): List<String>? {
        val info = AxmlManifest.fromApk(apkFile) ?: return null
        return if (info.permissions.isNotEmpty()) info.permissions
        else info.strings.filter { it.startsWith("android.permission.") }.distinct()
    }

    fun addInternetPermission(manifestFile: File, sacrifice: String): Boolean {
        if (sacrifice.length < TARGET.length) return false
        return try {
            val bytes = manifestFile.readBytes()
            if (bytes.size < 8 || u16(bytes, 0) != 0x0003) return false   // RES_XML_TYPE
            var off = u16(bytes, 2).toInt()
            var poolStart = -1
            while (off + 8 <= bytes.size) {
                if (u16(bytes, off) == 0x0001) { poolStart = off; break }
                val chunkSize = u32(bytes, off + 4)
                if (chunkSize <= 0) return false                          // 坏长度：放弃，避免死循环
                off += chunkSize
            }
            if (poolStart < 0) return false

            val headerSize   = u16(bytes, poolStart + 2)
            val stringCount  = u32(bytes, poolStart + 8)
            val flags        = u32(bytes, poolStart + 16)
            val stringsStart = u32(bytes, poolStart + 20)
            val isUtf8 = (flags and 0x100) != 0
            val offsetsStart = poolStart + headerSize
            val dataStart = poolStart + stringsStart
            if (stringCount <= 0 || stringCount > 200_000) return false
            if (offsetsStart < 0 || dataStart < 0 || dataStart > bytes.size) return false

            for (i in 0 until stringCount) {
                val strOff = dataStart + u32(bytes, offsetsStart + 4 * i)
                if (readStringAt(bytes, strOff, isUtf8) == sacrifice) {
                    if (!writeStringAt(bytes, strOff, TARGET, isUtf8)) return false
                    manifestFile.writeBytes(bytes)
                    return true
                }
            }
            false
        } catch (e: Exception) {
            false
        }
    }

    /**
     * 目标 APK 里一条可牺牲权限都没有时的兜底方案
     * （例如 Godot 导出的包，清单里一条 <uses-permission> 都没有）。
     *
     * 做法：
     *  1) 扩展字符串池，追加 "uses-permission" / "android.permission.INTERNET" / android 命名空间 URI
     *     （"name" 必须复用池里已有的索引，因为系统的 PackageParser 是拿
     *      attributeNameResID 去和 android.R.attr.name 比对的，新追加的字符串
     *      不在 resource map 里，ID 会拿到 -1）
     *  2) 在 <application> 之前插入一对 START_ELEMENT / END_ELEMENT chunk
     *  3) 只更新 root chunk 的 size 和字符串池自身的 size，平移后续字节；
     *     所有已有的字符串索引保持不变，因此不会破坏其它节点。
     *
     * 任何一步不符合预期（styleCount != 0、池头非 28、找不到 "name" / <application>）
     * 都直接放弃，绝不写出半成品。
     */
    fun insertInternetPermission(manifestFile: File): Boolean {
        return try {
            val bytes = manifestFile.readBytes()
            val out = buildManifestWithInternet(bytes) ?: return false
            manifestFile.writeBytes(out)
            true
        } catch (t: Throwable) {
            false
        }
    }

    /** 统一入口：先尝试"低危权限原地替换"；不行再"池追加 + 插入节点"。
     *  @return 结果描述（replaced:xxx / inserted），null 表示彻底失败 */
    fun ensureInternetPermission(manifestFile: File, sacrifice: String?): String? {
        if (sacrifice != null && addInternetPermission(manifestFile, sacrifice)) {
            return "replaced:$sacrifice"
        }
        if (insertInternetPermission(manifestFile)) return "inserted"
        return null
    }

    private fun buildManifestWithInternet(b: ByteArray): ByteArray? {
        if (b.size < 8 || u16(b, 0) != 0x0003) return null

        var off = u16(b, 2)
        var poolOff = -1
        var poolSize = 0
        var poolHdr = 0
        while (off + 8 <= b.size) {
            val t = u16(b, off)
            val cs = u32(b, off + 4)
            if (cs <= 0 || off + cs > b.size) return null
            if (t == 0x0001) { poolOff = off; poolSize = cs; poolHdr = u16(b, off + 2); break }
            off += cs
        }
        if (poolOff < 0 || poolHdr != 28 || poolSize <= 0) return null

        val count = u32(b, poolOff + 8)
        val styleCount = u32(b, poolOff + 12)
        val flags = u32(b, poolOff + 16)
        val stringsStart = u32(b, poolOff + 20)
        if (count <= 0 || count > 200_000 || styleCount != 0 || stringsStart <= 0) return null

        val utf8 = (flags and 0x100) != 0
        val offsetsStart = poolOff + poolHdr
        val dataStart = poolOff + stringsStart
        val strings = ArrayList<String>(count + 4)
        for (i in 0 until count) {
            val strOff = dataStart + u32(b, offsetsStart + i * 4)
            strings.add(readStringAt(b, strOff, utf8))
        }

        // "name" 必须已有（它在 resource map 覆盖范围内，属性名才能被系统识别）
        val iName = strings.indexOf("name")
        if (iName < 0) return null
        fun ensure(s: String): Int {
            val i = strings.indexOf(s)
            if (i >= 0) return i
            strings.add(s)
            return strings.size - 1
        }
        val iPerm = ensure("uses-permission")
        val iInternet = ensure(TARGET)
        val iNs = ensure("http://schemas.android.com/apk/res/android")

        // ---------- 重建字符串池 ----------
        val n = strings.size
        val data = java.io.ByteArrayOutputStream()
        val newOffsets = IntArray(n)
        for (i in 0 until n) {
            newOffsets[i] = data.size()
            val s = strings[i]
            if (utf8) {
                val u8 = s.toByteArray(Charsets.UTF_8)
                writeUtf8Len(data, s.length)
                writeUtf8Len(data, u8.size)
                data.write(u8)
                data.write(0)
            } else {
                val c = s.length
                data.write(c and 0xFF); data.write((c shr 8) and 0xFF)
                val tmp = s.toByteArray(Charsets.UTF_16LE)
                data.write(tmp)
                data.write(0); data.write(0)
            }
        }
        while (data.size() % 4 != 0) data.write(0)
        val dataBytes = data.toByteArray()
        val newPoolSize = 28 + n * 4 + dataBytes.size

        val newPool = ByteArray(newPoolSize)
        putU16(newPool, 0, 0x0001)
        putU16(newPool, 2, 28)
        putU32(newPool, 4, newPoolSize)
        putU32(newPool, 8, n)
        putU32(newPool, 12, 0)                                   // styleCount
        putU32(newPool, 16, flags and 0x1.inv())                 // 去掉 SORTED 标记
        putU32(newPool, 20, 28 + n * 4)                          // stringsStart
        putU32(newPool, 24, 0)                                   // stylesStart
        for (i in 0 until n) putU32(newPool, 28 + i * 4, newOffsets[i])
        System.arraycopy(dataBytes, 0, newPool, 28 + n * 4, dataBytes.size)

        // ---------- 找 <application> 插入点 ----------
        val afterOff = poolOff + poolSize
        val after = b.copyOfRange(afterOff, b.size)
        var insertAt = -1
        var p = 0
        while (p + 8 <= after.size) {
            val t = u16(after, p)
            val cs = u32(after, p + 4)
            if (cs <= 0 || p + cs > after.size) break
            if (t == 0x0102) {
                val ni = u32(after, p + 20)
                if (ni in strings.indices && strings[ni] == "application") { insertAt = p; break }
            }
            p += cs
        }
        if (insertAt < 0) return null

        val node = buildUsesPermissionNode(iPerm, iName, iInternet, iNs)
        val delta = newPoolSize - poolSize
        val total = b.size + delta + node.size

        val out = ByteArray(total)
        System.arraycopy(b, 0, out, 0, poolOff)
        putU32(out, 4, total)                                    // root chunk size
        System.arraycopy(newPool, 0, out, poolOff, newPoolSize)
        val base = poolOff + newPoolSize
        System.arraycopy(after, 0, out, base, insertAt)
        System.arraycopy(node, 0, out, base + insertAt, node.size)
        System.arraycopy(after, insertAt, out, base + insertAt + node.size, after.size - insertAt)
        return out
    }

    /** 一个 <uses-permission android:name="android.permission.INTERNET"/> 节点（56 + 24 字节） */
    private fun buildUsesPermissionNode(nameIdx: Int, attrNameIdx: Int, permIdx: Int, nsIdx: Int): ByteArray {
        val s = ByteArray(56)
        putU16(s, 0, 0x0102); putU16(s, 2, 16); putU32(s, 4, 56)
        putU32(s, 8, 1); putU32(s, 12, -1)
        putU32(s, 16, -1); putU32(s, 20, nameIdx)
        putU16(s, 24, 20); putU16(s, 26, 20); putU16(s, 28, 1)
        putU16(s, 30, 0); putU16(s, 32, 0); putU16(s, 34, 0)
        val a = 36
        putU32(s, a, nsIdx)
        putU32(s, a + 4, attrNameIdx)
        putU32(s, a + 8, permIdx)          // rawValue
        putU16(s, a + 12, 8)               // typedValue.size
        s[a + 14] = 0                      // res0
        s[a + 15] = 0x03                   // TYPE_STRING
        putU32(s, a + 16, permIdx)         // typedValue.data

        val e = ByteArray(24)
        putU16(e, 0, 0x0103); putU16(e, 2, 16); putU32(e, 4, 24)
        putU32(e, 8, 1); putU32(e, 12, -1)
        putU32(e, 16, -1); putU32(e, 20, nameIdx)
        return s + e
    }

    private fun writeUtf8Len(out: java.io.ByteArrayOutputStream, len: Int) {
        if (len > 0x7F) {
            out.write(((len shr 8) and 0x7F) or 0x80)
            out.write(len and 0xFF)
        } else {
            out.write(len)
        }
    }

    private fun putU16(b: ByteArray, off: Int, v: Int) {
        b[off] = (v and 0xFF).toByte()
        b[off + 1] = ((v shr 8) and 0xFF).toByte()
    }

    private fun putU32(b: ByteArray, off: Int, v: Int) {
        b[off] = (v and 0xFF).toByte()
        b[off + 1] = ((v shr 8) and 0xFF).toByte()
        b[off + 2] = ((v shr 16) and 0xFF).toByte()
        b[off + 3] = ((v shr 24) and 0xFF).toByte()
    }

    // ---------- 二进制读写辅助 ----------
    private fun u16(b: ByteArray, off: Int) =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    private fun u32(b: ByteArray, off: Int) =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8) or
        ((b[off + 2].toInt() and 0xFF) shl 16) or ((b[off + 3].toInt() and 0xFF) shl 24)

    private fun readLen(b: ByteArray, off: Int): Int {
        val first = b[off].toInt() and 0xFF
        return if (first and 0x80 != 0)
            ((first and 0x7F) shl 8) or (b[off + 1].toInt() and 0xFF)
        else first
    }

    private fun readStringAt(b: ByteArray, off: Int, isUtf8: Boolean): String {
        return if (isUtf8) {
            val h1 = if (b[off].toInt() and 0x80 != 0) 2 else 1
            val h2 = if (b[off + h1].toInt() and 0x80 != 0) 2 else 1
            val byteLen = readLen(b, off + h1)
            String(b, off + h1 + h2, byteLen, Charsets.UTF_8)
        } else {
            var len = u16(b, off)
            var header = 2
            if (len and 0x8000 != 0) {
                // AXML 扩展长度：((first & 0x7FFF) << 16) | second
                len = ((u16(b, off) and 0x7FFF) shl 16) or u16(b, off + 2)
                header = 4
            }
            String(b, off + header, len * 2, Charsets.UTF_16LE)
        }
    }

    private fun writeStringAt(b: ByteArray, off: Int, newStr: String, isUtf8: Boolean): Boolean {
        if (isUtf8) {
            val h1 = if (b[off].toInt() and 0x80 != 0) 2 else 1
            val h2 = if (b[off + h1].toInt() and 0x80 != 0) 2 else 1
            val oldByteLen = readLen(b, off + h1)
            val data = newStr.toByteArray(Charsets.UTF_8)
            val oldTotal = h1 + h2 + oldByteLen + 1
            // 只允许"等长或更短"的原地覆盖；长度字段非单字节时直接拒绝，避免踩坏池
            if (h1 != 1 || h2 != 1 || data.size > oldByteLen || off + oldTotal > b.size) return false
            b[off] = data.size.toByte()
            b[off + 1] = data.size.toByte()
            data.copyInto(b, off + 2)
            b[off + 2 + data.size] = 0
            for (i in (3 + data.size) until oldTotal) b[off + i] = 0
            return true
        } else {
            val oldLen = u16(b, off) and 0x7FFF
            val oldTotal = 2 + oldLen * 2 + 2
            val data = newStr.toByteArray(Charsets.UTF_16LE)
            if (newStr.length > oldLen || off + oldTotal > b.size) return false
            b[off] = (newStr.length and 0xFF).toByte()
            b[off + 1] = ((newStr.length shr 8) and 0xFF).toByte()
            data.copyInto(b, off + 2)
            b[off + 2 + data.size] = 0
            b[off + 3 + data.size] = 0
            for (i in (4 + data.size) until oldTotal) b[off + i] = 0
            return true
        }
    }
}
