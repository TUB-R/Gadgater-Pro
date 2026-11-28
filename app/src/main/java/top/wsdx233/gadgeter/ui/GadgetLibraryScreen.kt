package top.wsdx233.gadgeter.ui

import top.wsdx233.gadgeter.R
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.wsdx233.gadgeter.gadget.GadgetDownloader
import top.wsdx233.gadgeter.gadget.GadgetLibrary
import java.io.File

// Bottom-sheet based gadget library manager.
// onSelect is called with the chosen library File; the caller
// wires it into the patcher config.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GadgetLibrarySheet(
    onClose: () -> Unit,
    onSelect: (File) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf(listOf<File>()) }
    var busyMsg by remember { mutableStateOf<String?>(null) }
    var showDownload by remember { mutableStateOf(false) }
    var versions by remember { mutableStateOf(listOf<String>()) }
    var selectedVersion by remember { mutableStateOf("17.27.4") }
    var selectedArch by remember { mutableStateOf("arm64-v8a") }
    val archList = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")

    fun refresh() {
        entries = GadgetLibrary.list(context)
    }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            GadgetLibrary.ensureBuiltIn(context)
        }
        refresh()
    }

    // SAF picker: no storage permission required at all.
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                try {
                    val name = uri.lastPathSegment ?: "libgadget.so"
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        GadgetLibrary.importFromStream(context, name, input)
                    }
                    withContext(Dispatchers.Main) { refresh() }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) { busyMsg = context.getString(R.string.msg_import_failed, e.message ?: "?") }
                }
            }
        }
    }

    ModalBottomSheet(onDismissRequest = onClose) {
        Column(modifier = Modifier.padding(16.dp).fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.gadget_library_title), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.weight(1f))
                IconButton(onClick = { importLauncher.launch(arrayOf("*/*")) }) {
                    Icon(Icons.Default.Add, contentDescription = stringResource(R.string.cd_import))
                }
                TextButton(onClick = {
                    showDownload = !showDownload
                    if (showDownload && versions.isEmpty()) {
                        scope.launch(Dispatchers.IO) {
                            versions = GadgetDownloader.fetchVersions()
                            if (selectedVersion.isBlank()) {
                                selectedVersion = versions.first()
                            }
                        }
                    }
                }) {
                    Text(stringResource(R.string.lib_download), fontSize = 12.sp)
                }
            }

            if (busyMsg != null) {
                Text(busyMsg!!, fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
            }

            if (showDownload) {
                Column(modifier = Modifier.padding(vertical = 8.dp)) {
                    Text(stringResource(R.string.download_section), fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(6.dp))
                    // version dropdown
                    ExposedDropdownMenuBox(expanded = false, onExpandedChange = {}) {
                        OutlinedTextField(
                            value = selectedVersion,
                            onValueChange = { selectedVersion = it },
                            label = { Text(stringResource(R.string.version_label)) },
                            readOnly = false,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        archList.forEach { arch ->
                            FilterChip(
                                selected = selectedArch == arch,
                                onClick = { selectedArch = arch },
                                label = { Text(arch, fontSize = 11.sp) }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(
                        onClick = {
                            if (selectedVersion.isBlank()) return@Button
                            busyMsg = context.getString(R.string.msg_downloading)
                            scope.launch(Dispatchers.IO) {
                                val so = GadgetDownloader.downloadGadget(
                                    context, selectedArch, selectedVersion
                                ) { msg, _ ->
                                    busyMsg = msg
                                }
                                if (so != null) {
                                    val entryName = "libfrida-gadget-" + selectedVersion + "-" + selectedArch + ".so"
                                    val dest = File(GadgetLibrary.dir(context), entryName)
                                    if (dest.exists()) {
                                        withContext(Dispatchers.Main) {
                                            busyMsg = context.getString(R.string.msg_already_in_lib, entryName)
                                            refresh()
                                        }
                                    } else {
                                        try {
                                            so.copyTo(dest, overwrite = true)
                                            if (!dest.exists() || dest.length() == 0L) {
                                                withContext(Dispatchers.Main) {
                                                    busyMsg = "COPY FAILED: " + dest.absolutePath
                                                }
                                            } else {
                                                val count = GadgetLibrary.list(context).size
                                                withContext(Dispatchers.Main) {
                                                    busyMsg = context.getString(R.string.msg_saved_to, entryName) + " [lib=" + count + "] [" + dest.length() / 1024 / 1024 + "MB]"
                                                    refresh()
                                                }
                                            }
                                        } catch (e: Exception) {
                                            withContext(Dispatchers.Main) {
                                                busyMsg = "SAVE ERROR: " + (e.message ?: e.javaClass.simpleName)
                                            }
                                        }
                                    }
                                } else {
                                    withContext(Dispatchers.Main) { busyMsg = context.getString(R.string.msg_download_failed) }
                                }
                            }
                        }
                    ) {
                        Text(stringResource(R.string.download_to_library))
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            LazyColumn(modifier = Modifier.fillMaxHeight(0.6f)) {
                items(entries) { file ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(file.name, fontSize = 14.sp)
                            Text(
                                "%.1f MB".format(file.length() / 1024f / 1024f),
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        TextButton(onClick = { onSelect(file) }) { Text(stringResource(R.string.lib_select)) }
                        IconButton(onClick = {
                            scope.launch(Dispatchers.IO) {
                                GadgetLibrary.remove(context, file.name)
                                withContext(Dispatchers.Main) { refresh() }
                            }
                        }) {
                            Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.lib_delete))
                        }
                    }
                }
            }
        }
    }
}
