package top.wsdx233.gadgeter.patcher

import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterOutputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry

// Self-written ZIP packer replacing ZipOutputStream.
// - STORED entries: resources.arsc aligned to 4 bytes (Android 11+),
//   lib/*.so aligned to 16384 bytes (Android 15+ page alignment).
// - All .so files are forced STORED (fixes install failures caused
//   by DEFLATE'd native libs when extractNativeLibs=false).
// - Central Directory extra field length matches LFH exactly.

object ZipAligner {

    private const val LFH_SIG = 0x04034b50
    private const val CDH_SIG = 0x02014b50
    private const val EOCD_SIG = 0x06054b50

    private class CountingOutputStream(out: OutputStream) : FilterOutputStream(out) {
        var count: Long = 0L
            private set

        override fun write(b: Int) { out.write(b); count += 1 }

        override fun write(b: ByteArray, off: Int, len: Int) {
            out.write(b, off, len)
            count += len
        }

        fun writeShortLE(v: Int) {
            write(v and 0xFF)
            write((v shr 8) and 0xFF)
        }

        fun writeIntLE(v: Int) {
            write(v and 0xFF)
            write((v shr 8) and 0xFF)
            write((v shr 16) and 0xFF)
            write((v shr 24) and 0xFF)
        }
    }

    private class CentralRecord(
        val nameBytes: ByteArray,
        val crc: Long,
        val compressedSize: Int,
        val uncompressedSize: Int,
        val method: Int,
        val lfhOffset: Long,
        val padding: Int
    )

    private fun alignmentFor(name: String, method: Int): Int {
        if (method != ZipEntry.STORED) return 1
        return if (name.startsWith("lib/") && name.endsWith(".so")) 16384 else 4
    }

    private fun deflate(data: ByteArray): ByteArray {
        val def = Deflater(Deflater.BEST_SPEED, true)
        def.setInput(data)
        def.finish()
        val buf = ByteArrayOutputStream(data.size / 2)
        val tmp = ByteArray(8192)
        while (!def.finished()) {
            val n = def.deflate(tmp)
            buf.write(tmp, 0, n)
        }
        def.end()
        return buf.toByteArray()
    }

    private fun crc32(data: ByteArray): Long {
        val crc = CRC32()
        crc.update(data)
        return crc.value
    }

    fun zipAligned(
        sourceDirectory: File,
        zipFilePath: File,
        listener: ApkUtils.ProgressListener
    ) {
        val files = sourceDirectory.walkTopDown()
            .filter { it.isFile }
            .sortedBy { it.toRelativeString(sourceDirectory) }
            .toList()
        val total = files.size
        var count = 0
        val central = mutableListOf<CentralRecord>()

        CountingOutputStream(
            BufferedOutputStream(FileOutputStream(zipFilePath), 1 shl 20)
        ).use { out ->
            for (file in files) {
                val name = file.toRelativeString(sourceDirectory).replace("\\", "/")
                val raw = file.readBytes()

                val isSo = name.startsWith("lib/") && name.endsWith(".so")
                val isArsc = name == "resources.arsc"
                val isMedia = name.endsWith(".png") || name.endsWith(".jpg") ||
                        name.endsWith(".jpeg") || name.endsWith(".webp") ||
                        name.endsWith(".gif") || name.endsWith(".mp3") ||
                        name.endsWith(".mp4")
                val isStored = isSo || isArsc || isMedia

                val method = if (isStored) ZipEntry.STORED else ZipEntry.DEFLATED
                val data = if (isStored) raw else deflate(raw)
                val crc = crc32(raw)
                val nameBytes = name.toByteArray(Charsets.UTF_8)
                val alignment = alignmentFor(name, method)

                val lfhStart = out.count
                val dataStart = lfhStart + 30 + nameBytes.size
                val padding: Int = if (alignment > 1) {
                    val mod = (dataStart % alignment).toInt()
                    (alignment - mod) % alignment
                } else {
                    0
                }

                // Local File Header
                out.writeIntLE(LFH_SIG)
                out.writeShortLE(20)
                out.writeShortLE(0)
                out.writeShortLE(method)
                out.writeShortLE(0)
                out.writeShortLE(0x21)
                out.writeIntLE(crc.toInt())
                out.writeIntLE(data.size)
                out.writeIntLE(raw.size)
                out.writeShortLE(nameBytes.size)
                out.writeShortLE(padding)
                out.write(nameBytes)
                if (padding > 0) out.write(ByteArray(padding))
                out.write(data)

                central.add(
                    CentralRecord(nameBytes, crc, data.size, raw.size, method, lfhStart, padding)
                )

                count += 1
                if (count % 50 == 0) {
                    listener.onProgress(
                        "Aligned repack... " + count + " / " + total,
                        count.toFloat() / total.toFloat()
                    )
                }
            }

            // Central Directory
            val cdStart = out.count
            for (r in central) {
                out.writeIntLE(CDH_SIG)
                out.writeShortLE(20)
                out.writeShortLE(20)
                out.writeShortLE(0)
                out.writeShortLE(r.method)
                out.writeShortLE(0)
                out.writeShortLE(0x21)
                out.writeIntLE(r.crc.toInt())
                out.writeIntLE(r.compressedSize)
                out.writeIntLE(r.uncompressedSize)
                out.writeShortLE(r.nameBytes.size)
                out.writeShortLE(r.padding)
                out.writeShortLE(0)
                out.writeShortLE(0)
                out.writeShortLE(0)
                out.writeIntLE(0)
                out.writeIntLE(r.lfhOffset.toInt())
                out.write(r.nameBytes)
                if (r.padding > 0) out.write(ByteArray(r.padding))
            }
            val cdSize = (out.count - cdStart).toInt()
            val cdEntries = central.size

            // End of Central Directory
            out.writeIntLE(EOCD_SIG)
            out.writeShortLE(0)
            out.writeShortLE(0)
            out.writeShortLE(cdEntries)
            out.writeShortLE(cdEntries)
            out.writeIntLE(cdSize)
            out.writeIntLE(cdStart.toInt())
            out.writeShortLE(0)
        }
        listener.onProgress("Aligned repack complete", 1.0f)
    }
}
