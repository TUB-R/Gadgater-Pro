package top.wsdx233.gadgeter.gadget

import android.content.Context
import java.io.File
import java.io.InputStream

// Unified gadget library stored in app-private storage.
// Everything the patcher can use lives here:
//   - the built-in arm64 gadget (imported from assets on first use)
//   - gadgets downloaded from GitHub (via GadgetDownloader)
//   - gadgets imported by the user through SAF (no storage permission
//     is ever needed, we only read the stream the picker gives us)
object GadgetLibrary {

    fun dir(context: Context): File {
        val d = File(context.filesDir, "gadget_library")
        if (!d.exists()) d.mkdirs()
        return d
    }

    fun list(context: Context): List<File> {
        return dir(context).listFiles()?.filter { it.isFile && it.name.endsWith(".so") }?.sortedBy { it.name } ?: emptyList()
    }

    // Copies a stream (from SAF picker or download) into the library.
    // The file name is normalized so loadLibrary() injection works:
    // it must look like lib<name>.so
    fun importFromStream(context: Context, originalName: String, input: InputStream): File {
        var name = originalName.substringAfterLast('/')
        if (!name.endsWith(".so")) name = name + ".so"
        if (!name.startsWith("lib")) name = "lib" + name
        // avoid collisions
        var candidate = File(dir(context), name)
        if (candidate.exists()) {
            val stem = name.removeSuffix(".so")
            candidate = File(dir(context), stem + "_" + System.currentTimeMillis() + ".so")
        }
        candidate.outputStream().use { out -> input.copyTo(out) }
        return candidate
    }

    fun remove(context: Context, name: String): Boolean {
        return File(dir(context), name).delete()
    }

    // Registers the built-in arm64 asset into the library once.
    // Returns the library entry name.
    fun ensureBuiltIn(context: Context): String {
        val entryName = "libfrida-gadget-arm64-17.27.4.so"
        val target = File(dir(context), entryName)
        if (!target.exists()) {
            context.assets.open(BUILTIN_ASSET_NAME).use { input ->
                target.outputStream().use { out -> input.copyTo(out) }
            }
        }
        return entryName
    }

    const val BUILTIN_ASSET_NAME = "frida-gadget-17.27.4-android-arm64.so"

    // Finds a library gadget matching a version + android ABI.
    // Matches both naming schemes:
    //   downloaded: libfrida-gadget-<version>-<arch>.so
    //   built-in:   libfrida-gadget-arm64-<version>.so
    fun findExisting(context: Context, version: String, arch: String): File? {
        // Exact-match both library naming rules (substring matching was
        // wrong: empty arch matched everything, "x86" matched "x86_64").
        //   downloaded: libfrida-gadget-<version>-<abi>.so
        //   built-in:   libfrida-gadget-<abi>-<version>.so
        if (version.isBlank() || arch.isBlank()) return null
        val abi = when (arch) {
            "arm64-v8a" -> "arm64"
            "armeabi-v7a" -> "arm"
            "x86_64" -> "x86_64"
            "x86" -> "x86"
            else -> arch
        }
        val downloadedName = "libfrida-gadget-$version-$arch.so"
        val builtInName = "libfrida-gadget-$abi-$version.so"
        return list(context).firstOrNull { it.name == downloadedName || it.name == builtInName }
    }
}
