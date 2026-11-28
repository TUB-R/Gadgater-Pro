package top.wsdx233.gadgeter.ui

import android.os.Build

import android.util.Log

import android.graphics.drawable.Icon
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.media3.exoplayer.offline.Download
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import top.wsdx233.gadgeter.R
import top.wsdx233.gadgeter.util.AppExtractor
import top.wsdx233.gadgeter.util.AppInfo
import top.wsdx233.gadgeter.gadget.GadgetDownloader
import top.wsdx233.gadgeter.gadget.GadgetLibrary
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

private const val PREFS_NAME = "gadgeter_config"
private const val KEY_GADGET_CONFIG = "gadget_config_json"

/** 递归统计目录/文件体积（字节） */
private fun dirSize(file: File?): Long {
    if (file == null || !file.exists()) return 0L
    if (file.isFile) return file.length()
    return file.listFiles()?.sumOf { dirSize(it) } ?: 0L
}

/** 体积人类可读化 */
private fun formatSize(bytes: Long): String = when {
    bytes >= 1L shl 30 -> String.format(java.util.Locale.US, "%.1f GB", bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1L shl 20).toDouble())
    bytes >= 1L shl 10 -> String.format(java.util.Locale.US, "%.0f KB", bytes / (1L shl 10).toDouble())
    else -> "$bytes B"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(onStartProcessing: (String) -> Unit) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var isLoadingApps by remember { mutableStateOf(false) }
    var installedApps by remember { mutableStateOf(emptyList<AppInfo>()) }
    var showAppDialog by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    // ===== 缓存体积显示：清理按钮左侧的括号 =====
    var cacheSizeText by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        while (true) {
            cacheSizeText = withContext(Dispatchers.IO) {
                formatSize(dirSize(context.cacheDir))
            }
            kotlinx.coroutines.delay(2000L)
        }
    }
    
    val defaultConfig = """
{
  "interaction": {
    "type": "listen",
    "address": "127.0.0.1",
    "port": 27042,
    "on_load": "resume"
  }
}
    """.trimIndent()
    var gadgetConfig by remember { mutableStateOf(defaultConfig) }

    var selectedTab by remember { mutableIntStateOf(0) }
    var fridaVersion by remember { mutableStateOf("17.27.4") }
    var fridaVersions by remember { mutableStateOf(emptyList<String>()) }
    var isFetchingVersions by remember { mutableStateOf(false) }
    var showVersionsDialog by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var showLibrary by remember { mutableStateOf(false) }
    var showOverwriteDialog by remember { mutableStateOf(false) }
    var overwriteMsg by remember { mutableStateOf("") }
    var overwriteConfirmed by remember { mutableStateOf(false) }
    var overwriteHits by remember { mutableStateOf(listOf<Pair<String, File>>()) }
    
    var isConfigVisible by remember { mutableStateOf(false) }
    var fridaLocalPath by remember { mutableStateOf("") }
    var customSoName by remember { mutableStateOf("libfrida-gadget.so") }
    
    // Architecture selection: 0 = auto-detect, 1 = manual
    var archMode by remember { mutableIntStateOf(0) }
    val allArchitectures = remember { listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64") }
    val selectedArchitectures = remember { mutableStateListOf<String>() }
    var appSearchQuery by remember { mutableStateOf("") }

    // Dialog states
    var showSoNameWarningDialog by remember { mutableStateOf(false) }
    var pendingApkPath by remember { mutableStateOf<String?>(null) }
    var soNameCorrected by remember { mutableStateOf("") }

    // String resources for snackbar messages
    val configSavedMsg = stringResource(R.string.config_saved)
    val configLoadedMsg = stringResource(R.string.config_loaded)
    val configResetMsg = stringResource(R.string.config_reset)
    val noSavedConfigMsg = stringResource(R.string.no_saved_config)
    val cacheClearedMsg = stringResource(R.string.cache_cleared)
    val cacheClearFailedMsg = stringResource(R.string.cache_clear_failed)

    fun validateAndCorrectSoName(name: String): String {
        var corrected = name
        if (!corrected.startsWith("lib")) {
            corrected = "lib$corrected"
        }
        if (!corrected.endsWith(".so")) {
            corrected = "$corrected.so"
        }
        return corrected
    }

    fun isSoNameValid(name: String): Boolean {
        return name.startsWith("lib") && name.endsWith(".so")
    }

    fun processWithConfig(apkPath: String) {
        // Check so name validity first
        val soName = customSoName.ifBlank { "libfrida-gadget.so" }
        if (!isSoNameValid(soName)) {
            soNameCorrected = validateAndCorrectSoName(soName)
            pendingApkPath = apkPath
            showSoNameWarningDialog = true
            return
        }

        // Library check: online mode + same version already in library
        // -> ask user: overwrite via network, or use the local one.
        if (selectedTab == 0 && !overwriteConfirmed) {
            // Check EVERY candidate arch against the library (exact match).
            val candidateArchs = if (archMode == 1 && selectedArchitectures.isNotEmpty()) {
                selectedArchitectures.toList()
            } else {
                Build.SUPPORTED_ABIS.filter { it in allArchitectures }.distinct()
            }
            val hits = candidateArchs.mapNotNull { arch ->
                GadgetLibrary.findExisting(context, fridaVersion, arch)?.let { arch to it }
            }
            val mappingFile = File(context.cacheDir, "gadget_local_archs.txt")
            if (hits.isEmpty()) {
                // Nothing matched: drop stale mapping from a previous run
                // so old choices can't leak into this injection.
                if (mappingFile.exists()) mappingFile.delete()
            } else {
                overwriteHits = hits
                overwriteMsg = hits.joinToString("\n") { (arch, f) -> "$arch: ${f.name}" }
                pendingApkPath = apkPath
                showOverwriteDialog = true
                return
            }
        }
        
        coroutineScope.launch {
            File(context.cacheDir, "gadget_config.json").writeText(gadgetConfig)
            File(context.cacheDir, "gadget_version.txt").writeText(fridaVersion)
            File(context.cacheDir, "gadget_so_name.txt").writeText(soName)
            File(context.cacheDir, "gadget_source_type.txt").writeText(selectedTab.toString())
            
            // Save architecture config
            val archFile = File(context.cacheDir, "gadget_arch_mode.txt")
            archFile.writeText(archMode.toString())
            val archListFile = File(context.cacheDir, "gadget_arch_list.txt")
            if (archMode == 1 && selectedArchitectures.isNotEmpty()) {
                archListFile.writeText(selectedArchitectures.joinToString(","))
            } else {
                if (archListFile.exists()) archListFile.delete()
            }
            
            val gFile = File(context.cacheDir, "gadget_local_path.txt")
            if (selectedTab == 1 && fridaLocalPath.isNotBlank()) {
                gFile.writeText(fridaLocalPath)
            } else {
                if (gFile.exists()) gFile.delete()
            }
            
            onStartProcessing(apkPath)
            overwriteConfirmed = false
        }
    }

    fun doProcessWithCurrentSoName(apkPath: String) {
        coroutineScope.launch {
            val soName = customSoName.ifBlank { "libfrida-gadget.so" }
            File(context.cacheDir, "gadget_config.json").writeText(gadgetConfig)
            File(context.cacheDir, "gadget_version.txt").writeText(fridaVersion)
            File(context.cacheDir, "gadget_so_name.txt").writeText(soName)
            File(context.cacheDir, "gadget_source_type.txt").writeText(selectedTab.toString())
            
            val archFile = File(context.cacheDir, "gadget_arch_mode.txt")
            archFile.writeText(archMode.toString())
            val archListFile = File(context.cacheDir, "gadget_arch_list.txt")
            if (archMode == 1 && selectedArchitectures.isNotEmpty()) {
                archListFile.writeText(selectedArchitectures.joinToString(","))
            } else {
                if (archListFile.exists()) archListFile.delete()
            }
            
            val gFile = File(context.cacheDir, "gadget_local_path.txt")
            if (selectedTab == 1 && fridaLocalPath.isNotBlank()) {
                gFile.writeText(fridaLocalPath)
            } else {
                if (gFile.exists()) gFile.delete()
            }
            
            onStartProcessing(apkPath)
        }
    }
    
        fun fetchFridaVersions() {
        // Uses GadgetDownloader.fetchVersions():
        // tries GitHub API through gh-proxy.org mirrors first,
        // falls back to a built-in version list so the dialog
        // always has content to show.
        if (fridaVersions.isNotEmpty()) {
            showVersionsDialog = true
            return
        }
        isFetchingVersions = true
        coroutineScope.launch(Dispatchers.IO) {
            val versions = GadgetDownloader.fetchVersions()
            withContext(Dispatchers.Main) {
                fridaVersions = versions
                isFetchingVersions = false
                showVersionsDialog = true
            }
        }
    }

    val fileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let {
            coroutineScope.launch {
                val cacheFile = File(context.cacheDir, "selected_app.apk")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(cacheFile).use { output ->
                        input.copyTo(output)
                    }
                }
                processWithConfig(cacheFile.absolutePath)
            }
        }
    }

    val gadgetLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let {
            coroutineScope.launch {
                val cacheFile = File(context.cacheDir, "custom_gadget.so")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(cacheFile).use { output ->
                        input.copyTo(output)
                    }
                }
                fridaLocalPath = cacheFile.absolutePath
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name), fontWeight = FontWeight.Bold) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                actions = {
                    if (cacheSizeText.isNotEmpty()) {
                        Text(
                            text = cacheSizeText,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.align(Alignment.CenterVertically)
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    IconButton(onClick = {
                        coroutineScope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    context.cacheDir.listFiles()?.forEach { file ->
                                        file.deleteRecursively()
                                    }
                                }
                                cacheSizeText = formatSize(0L)
                                snackbarHostState.showSnackbar(cacheClearedMsg)
                            } catch (e: Exception) {
                                snackbarHostState.showSnackbar(cacheClearFailedMsg)
                            }
                        }
                    }) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = stringResource(R.string.clear_cache),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.Top,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                stringResource(R.string.inject_gadget_title),
                fontSize = 32.sp,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                stringResource(R.string.inject_gadget_desc),
                fontSize = 16.sp,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                modifier = Modifier.padding(horizontal = 16.dp),
                textAlign = TextAlign.Center
            )
            
            Spacer(modifier = Modifier.height(24.dp))
            
            val tabs = listOf(
                stringResource(R.string.source_online),
                stringResource(R.string.source_local)
            )
            
            TabRow(
                selectedTabIndex = selectedTab,
                containerColor = Color.Transparent,
                divider = {}
            ) {
                tabs.forEachIndexed { index, title ->
                    Tab(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        text = { Text(title, fontWeight = if (selectedTab == index) FontWeight.Bold else FontWeight.Normal) }
                    )
                }
            }
            
            Spacer(modifier = Modifier.height(24.dp))
            
            AnimatedContent(
                targetState = selectedTab,
                transitionSpec = {
                    if (targetState > initialState) {
                        slideInHorizontally(initialOffsetX = { it }) + fadeIn() togetherWith slideOutHorizontally(targetOffsetX = { -it }) + fadeOut()
                    } else {
                        slideInHorizontally(initialOffsetX = { -it }) + fadeIn() togetherWith slideOutHorizontally(targetOffsetX = { it }) + fadeOut()
                    }
                }
            ) { tab ->
                Column {
                    when (tab) {
                        0 -> {
                            OutlinedTextField(
                                value = fridaVersion,
                                onValueChange = { fridaVersion = it },
                                label = { Text(stringResource(R.string.select_frida_version)) },
                                modifier = Modifier.fillMaxWidth(),
                                trailingIcon = {
                                    IconButton(onClick = { fetchFridaVersions() }) {
                                        if (isFetchingVersions) {
                                            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                                        } else {
                                            Icon(Icons.AutoMirrored.Filled.List, contentDescription = "Fetch Versions")
                                        }
                                    }
                                },
                                singleLine = true
                            )
                        }
                        1 -> {
                            // Library picker: opens the unified gadget library
                            // (built-in + downloaded + user-imported).
                            // No storage permission is ever needed.
                            Button(
                                onClick = { showLibrary = true },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Gadgater/本地")
                            }
                            if (fridaLocalPath.isNotBlank()) {
                                Text(
                                    stringResource(R.string.selected_file, fridaLocalPath.substringAfterLast('/')),
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 4.dp)
                                )
                            }
                        }
                        2 -> {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text(
                                        stringResource(R.string.builtin_info),
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.5f))
                                            .padding(12.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Info,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.tertiary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            stringResource(R.string.builtin_cleanup_message),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onTertiaryContainer
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Architecture selection (only for Remote Download and Manual Specification)
            AnimatedVisibility(
                visible = selectedTab != 2,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Column {
                    Spacer(modifier = Modifier.height(16.dp))
                    
                    Text(
                        text = stringResource(R.string.arch_selection_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                    
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = archMode == 0,
                            onClick = { archMode = 0 },
                            label = { Text(stringResource(R.string.arch_auto_detect)) },
                            leadingIcon = if (archMode == 0) {
                                { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                            } else null,
                            modifier = Modifier.weight(1f),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        )
                        FilterChip(
                            selected = archMode == 1,
                            onClick = { archMode = 1 },
                            label = { Text(stringResource(R.string.arch_manual_select)) },
                            leadingIcon = if (archMode == 1) {
                                { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                            } else null,
                            modifier = Modifier.weight(1f),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        )
                    }
                    
                    AnimatedVisibility(
                        visible = archMode == 1,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically()
                    ) {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                            )
                        ) {
                            Column(modifier = Modifier.padding(8.dp)) {
                                allArchitectures.forEach { arch ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable {
                                                if (selectedArchitectures.contains(arch)) {
                                                    selectedArchitectures.remove(arch)
                                                } else {
                                                    selectedArchitectures.add(arch)
                                                }
                                            }
                                            .padding(horizontal = 8.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Checkbox(
                                            checked = selectedArchitectures.contains(arch),
                                            onCheckedChange = { checked ->
                                                if (checked) {
                                                    if (!selectedArchitectures.contains(arch)) selectedArchitectures.add(arch)
                                                } else {
                                                    selectedArchitectures.remove(arch)
                                                }
                                            }
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = arch,
                                            style = MaterialTheme.typography.bodyLarge
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            
            OutlinedTextField(
                value = customSoName,
                onValueChange = { customSoName = it },
                label = { Text(stringResource(R.string.custom_so_name)) },
                placeholder = { Text(stringResource(R.string.default_so_name)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            
            Spacer(modifier = Modifier.height(16.dp))
            
            OutlinedButton(
                onClick = { isConfigVisible = !isConfigVisible },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(if (isConfigVisible) stringResource(R.string.hide_config) else stringResource(R.string.show_config))
            }
            
            AnimatedVisibility(
                visible = isConfigVisible,
                enter = fadeIn(spring(stiffness = Spring.StiffnessLow)) + expandVertically(),
                exit = fadeOut(spring(stiffness = Spring.StiffnessLow)) + shrinkVertically()
            ) {
                Column {
                    Spacer(modifier = Modifier.height(16.dp))
                    OutlinedTextField(
                        value = gadgetConfig,
                        onValueChange = { gadgetConfig = it },
                        label = { Text(stringResource(R.string.config_json)) },
                        modifier = Modifier.fillMaxWidth().height(160.dp),
                        textStyle = androidx.compose.ui.text.TextStyle(
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                            fontSize = 12.sp
                        )
                    )
                    
                    Spacer(modifier = Modifier.height(12.dp))
                    
                    // Save / Load / Default buttons
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Save Button
                        FilledTonalButton(
                            onClick = {
                                val prefs = context.getSharedPreferences(PREFS_NAME, 0)
                                prefs.edit().putString(KEY_GADGET_CONFIG, gadgetConfig).apply()
                                coroutineScope.launch {
                                    snackbarHostState.showSnackbar(configSavedMsg)
                                }
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        ) {
                            Icon(Icons.Default.Done, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.save_config), fontSize = 13.sp)
                        }
                        
                        // Load Button
                        FilledTonalButton(
                            onClick = {
                                val prefs = context.getSharedPreferences(PREFS_NAME, 0)
                                val saved = prefs.getString(KEY_GADGET_CONFIG, null)
                                if (saved != null) {
                                    gadgetConfig = saved
                                    coroutineScope.launch {
                                        snackbarHostState.showSnackbar(configLoadedMsg)
                                    }
                                } else {
                                    coroutineScope.launch {
                                        snackbarHostState.showSnackbar(noSavedConfigMsg)
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.load_config), fontSize = 13.sp)
                        }
                        
                        // Default Button
                        OutlinedButton(
                            onClick = {
                                gadgetConfig = defaultConfig
                                coroutineScope.launch {
                                    snackbarHostState.showSnackbar(configResetMsg)
                                }
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.Clear, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.default_config), fontSize = 13.sp)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(32.dp))

            ActionCard(
                title = stringResource(R.string.select_local_file),
                subtitle = stringResource(R.string.select_local_file_desc),
                icon = Icons.Default.AddCircle,
                onClick = { fileLauncher.launch("application/vnd.android.package-archive") }
            )

            Spacer(modifier = Modifier.height(16.dp))

            ActionCard(
                title = stringResource(R.string.extract_from_device),
                subtitle = stringResource(R.string.extract_from_device_desc),
                icon = Icons.Default.List,
                onClick = {
                    isLoadingApps = true
                    showAppDialog = true
                    coroutineScope.launch {
                        installedApps = AppExtractor.getInstalledApps(context)
                        isLoadingApps = false
                    }
                }
            )
            
            // Padding at bottom to scroll completely
            Spacer(modifier = Modifier.height(48.dp))
        }
    }

    // Library name warning dialog
    if (showSoNameWarningDialog) {
        AlertDialog(
            onDismissRequest = { showSoNameWarningDialog = false },
            icon = {
                Icon(
                    Icons.Default.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(28.dp)
                )
            },
            title = {
                Text(
                    stringResource(R.string.so_name_warning_title),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    stringResource(R.string.so_name_warning_message, customSoName),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                FilledTonalButton(
                    onClick = {
                        customSoName = soNameCorrected
                        showSoNameWarningDialog = false
                        pendingApkPath?.let { path ->
                            doProcessWithCurrentSoName(path)
                        }
                        pendingApkPath = null
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                ) {
                    Text(stringResource(R.string.auto_correct))
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = {
                        showSoNameWarningDialog = false
                        pendingApkPath?.let { path ->
                            doProcessWithCurrentSoName(path)
                        }
                        pendingApkPath = null
                    },
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(stringResource(R.string.keep_as_is))
                }
            },
            shape = RoundedCornerShape(24.dp)
        )
    }

    if (showOverwriteDialog) {
        AlertDialog(
            onDismissRequest = { showOverwriteDialog = false },
            title = { Text(stringResource(R.string.overwrite_title)) },
            text = { Text(overwriteMsg) },
            confirmButton = {
                TextButton(onClick = {
                    showOverwriteDialog = false
                    // Overwrite via network: drop the local-arch mapping.
                    File(context.cacheDir, "gadget_local_archs.txt").delete()
                    val p = pendingApkPath
                    pendingApkPath = null
                    overwriteConfirmed = true
                    if (p != null) processWithConfig(p)
                }) { Text(stringResource(R.string.overwrite_download)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    showOverwriteDialog = false
                    // Use local for every matched arch; arches without a
                    // local file still go through network download.
                    val mapping = overwriteHits.joinToString(",") { (arch, f) -> "$arch=${f.absolutePath}" }
                    File(context.cacheDir, "gadget_local_archs.txt").writeText(mapping)
                    val p = pendingApkPath
                    pendingApkPath = null
                    overwriteConfirmed = true
                    if (p != null) processWithConfig(p)
                }) { Text(stringResource(R.string.use_local)) }
            }
        )
    }

    if (showLibrary) {
        GadgetLibrarySheet(
            onClose = { showLibrary = false },
            onSelect = { file ->
                fridaLocalPath = file.absolutePath
                customSoName = file.name
                showLibrary = false
            }
        )
    }

    if (showVersionsDialog) {
        Log.d("HomeScreen", "Drawing VersionsDialog: versions count=${fridaVersions.size}")
        val filteredVersions = fridaVersions.filter { it.contains(searchQuery, ignoreCase = true) }
        ModalBottomSheet(
            onDismissRequest = { showVersionsDialog = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            Column(modifier = Modifier.padding(16.dp).fillMaxHeight(0.8f)) {
                Text(stringResource(R.string.select_frida_version), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(16.dp))
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    label = { Text(stringResource(R.string.search_versions)) },
                    modifier = Modifier.fillMaxWidth(),
                    trailingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true
                )
                Spacer(modifier = Modifier.height(16.dp))
                LazyColumn {
                    items(filteredVersions) { ver ->
                        ListItem(
                            headlineContent = { Text(ver) },
                            modifier = Modifier.clickable {
                                fridaVersion = ver
                                showVersionsDialog = false
                            },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                        )
                        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f))
                    }
                }
            }
        }
    }

    if (showAppDialog) {
        val filteredApps = installedApps.filter { 
            it.name.contains(appSearchQuery, ignoreCase = true) || 
            it.packageName.contains(appSearchQuery, ignoreCase = true) 
        }
        ModalBottomSheet(
            onDismissRequest = { showAppDialog = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            Column(modifier = Modifier.padding(16.dp).fillMaxHeight(0.9f)) {
                Text(stringResource(R.string.select_installed_app), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(16.dp))
                OutlinedTextField(
                    value = appSearchQuery,
                    onValueChange = { appSearchQuery = it },
                    label = { Text(stringResource(R.string.search_apps)) },
                    modifier = Modifier.fillMaxWidth(),
                    trailingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true
                )
                Spacer(modifier = Modifier.height(16.dp))
                if (isLoadingApps) {
                    Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else {
                    LazyColumn(modifier = Modifier.weight(1f)) {
                        items(filteredApps) { app ->
                            ListItem(
                                headlineContent = { Text(app.name) },
                                supportingContent = { Text(app.packageName) },
                                modifier = Modifier.clickable {
                                    showAppDialog = false
                                    processWithConfig(app.sourceDir)
                                },
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                            )
                            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ActionCard(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit
) {
    ElevatedCard(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(24.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(48.dp)
            )
            Spacer(modifier = Modifier.width(16.dp))
            Column {
                Text(
                    text = title,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = subtitle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 14.sp
                )
            }
        }
    }
}
