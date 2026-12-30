package com.uniqueroute.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uniqueroute.android.data.InstalledAppInfo
import com.uniqueroute.android.ui.screens.DashboardScreen
import com.uniqueroute.android.ui.screens.LogsSetupScreen
import com.uniqueroute.android.ui.screens.SettingsScreen
import com.uniqueroute.android.ui.screens.UsedIpsScreen
import com.uniqueroute.android.ui.theme.BgDark
import com.uniqueroute.android.ui.theme.BorderDark
import com.uniqueroute.android.ui.theme.PrimaryBlue
import com.uniqueroute.android.ui.theme.SurfaceDark
import com.uniqueroute.android.ui.theme.TextMuted
import com.uniqueroute.android.ui.theme.TextPrimary
import com.uniqueroute.android.ui.theme.UniqueRouteTheme
import com.uniqueroute.android.vpn.UniqueRouteVpnService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class NavTab(val label: String, val icon: ImageVector)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as UniqueRouteApp

        setContent {
            UniqueRouteTheme {
                UniqueRouteRoot(app)
            }
        }
    }
}

@Composable
private fun UniqueRouteRoot(app: UniqueRouteApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val config by app.configStore.config.collectAsStateWithLifecycle()
    val snapshot by app.coordinator.snapshot.collectAsStateWithLifecycle()
    val usedRecords by app.usedIpStore.records.collectAsStateWithLifecycle()
    val logs by app.logger.logs.collectAsStateWithLifecycle()

    var selectedTab by remember { mutableIntStateOf(0) }
    var installedApps by remember { mutableStateOf<List<InstalledAppInfo>>(emptyList()) }

    val tabs = remember {
        listOf(
            NavTab("Apps", Icons.Default.Apps),
            NavTab("Settings", Icons.Default.Settings),
            NavTab("Used IPs", Icons.Default.History),
            NavTab("Setup", Icons.Default.Terminal)
        )
    }

    // Load installed user apps with INTERNET permission
    LaunchedEffect(Unit) {
        installedApps = withContext(Dispatchers.IO) {
            loadInternetApps(context.packageManager, context.packageName)
        }
    }

    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            UniqueRouteVpnService.start(context)
        } else {
            app.logger.warn("VPN", "User denied Android VPN permission dialog")
            Toast.makeText(context, "VPN permission is required to connect", Toast.LENGTH_SHORT).show()
        }
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            app.logger.success("Setup", "Notification permission granted")
        } else {
            app.logger.warn("Setup", "Notification permission denied — notification controls hidden")
        }
    }

    var pendingExportContent by remember { mutableStateOf("") }
    val exportSafLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(pendingExportContent.toByteArray(Charsets.UTF_8))
                    }
                }.onSuccess {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, "Exported successfully", Toast.LENGTH_SHORT).show()
                    }
                }.onFailure { err ->
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, "Export failed: ${err.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    fun requestConnect() {
        if (config.selectedPackages.isEmpty()) {
            Toast.makeText(context, "Select at least 1 target app first", Toast.LENGTH_LONG).show()
            app.logger.warn("VPN", "Connect blocked: 0 apps selected")
            return
        }
        val prep = VpnService.prepare(context)
        if (prep != null) {
            vpnPermissionLauncher.launch(prep)
        } else {
            UniqueRouteVpnService.start(context)
        }
    }

    fun requestIgnoreBatteryOptimization() {
        runCatching {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:${context.packageName}")
            }
            context.startActivity(intent)
        }.onFailure {
            Toast.makeText(context, "Open Settings → Apps → UniqueRoute → Battery", Toast.LENGTH_LONG).show()
        }
    }

    Scaffold(
        containerColor = BgDark,
        bottomBar = {
            NavigationBar(
                containerColor = SurfaceDark,
                tonalElevation = androidx.compose.ui.unit.Dp(0f)
            ) {
                tabs.forEachIndexed { idx, tab ->
                    NavigationBarItem(
                        selected = selectedTab == idx,
                        onClick = { selectedTab = idx },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = PrimaryBlue,
                            selectedTextColor = TextPrimary,
                            unselectedIconColor = TextMuted,
                            unselectedTextColor = TextMuted,
                            indicatorColor = BorderDark
                        )
                    )
                }
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when (selectedTab) {
                0 -> DashboardScreen(
                    snapshot = snapshot,
                    config = config,
                    installedApps = installedApps,
                    onConnect = { requestConnect() },
                    onDisconnect = { UniqueRouteVpnService.stop(context) },
                    onRotate = { UniqueRouteVpnService.rotate(context) },
                    onTogglePackage = { pkg ->
                        scope.launch {
                            app.configStore.update { cur ->
                                val next = cur.selectedPackages.toMutableSet()
                                if (!next.add(pkg)) next.remove(pkg)
                                cur.copy(selectedPackages = next)
                            }
                        }
                    },
                    onRunSelfTest = { app.coordinator.runNoLeakSelfTest() },
                    onRunApiTest = { url ->
                        scope.launch {
                            app.configStore.update { it.copy(lastApiTestUrl = url) }
                        }
                        app.coordinator.runApiTest(url)
                    }
                )
                1 -> SettingsScreen(
                    config = config,
                    onUpdateConfig = { transform ->
                        scope.launch { app.configStore.update(transform) }
                    },
                    onRefreshFeedsNow = {
                        scope.launch {
                            val count = app.coordinator.refreshFeedsNow()
                            withContext(Dispatchers.Main) {
                                Toast.makeText(context, "Loaded $count raw proxies", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    onExportUsedIpsTxt = {
                        pendingExportContent = app.usedIpStore.exportTxtContent()
                        exportSafLauncher.launch("used_ips.txt")
                    },
                    onClearUnusedCache = {
                        scope.launch {
                            app.coordinator.clearUnusedCache()
                            withContext(Dispatchers.Main) {
                                Toast.makeText(context, "Unused cache cleared", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    onClearUsedIpsConfirmed = {
                        scope.launch {
                            app.usedIpStore.clearAllHistoryConfirmed()
                            withContext(Dispatchers.Main) {
                                Toast.makeText(context, "used_ips.txt cleared", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                )
                2 -> UsedIpsScreen(
                    records = usedRecords,
                    onExportTxt = {
                        pendingExportContent = app.usedIpStore.exportTxtContent()
                        exportSafLauncher.launch("used_ips.txt")
                    },
                    onExportCsv = {
                        pendingExportContent = app.usedIpStore.exportCsvContent()
                        exportSafLauncher.launch("used_ips_log.csv")
                    }
                )
                3 -> {
                    val vpnReady = VpnService.prepare(context) == null
                    val notifReady = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        ContextCompat.checkSelfPermission(
                            context, Manifest.permission.POST_NOTIFICATIONS
                        ) == PackageManager.PERMISSION_GRANTED
                    } else true
                    val pm = context.getSystemService(PowerManager::class.java)
                    val batteryExempt = pm?.isIgnoringBatteryOptimizations(context.packageName) == true
                    val torBinReady = app.coordinator.torController.isBinaryAvailable()
                    val hevReady = runCatching {
                        System.loadLibrary("hev-socks5-tunnel")
                        true
                    }.getOrDefault(false)

                    LogsSetupScreen(
                        logs = logs,
                        vpnReady = vpnReady,
                        notifReady = notifReady,
                        batteryExempt = batteryExempt,
                        torBinReady = torBinReady,
                        hevReady = hevReady,
                        selectedAppsCount = config.selectedPackages.size,
                        onRequestVpn = {
                            val prep = VpnService.prepare(context)
                            if (prep != null) vpnPermissionLauncher.launch(prep)
                        },
                        onRequestNotif = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                        onRequestBattery = { requestIgnoreBatteryOptimization() },
                        onGoToAppsTab = { selectedTab = 0 },
                        onClearLogs = { app.logger.clear() },
                        onExportLogs = {
                            pendingExportContent = app.logger.exportText()
                            exportSafLauncher.launch("uniqueroute_logs.txt")
                        }
                    )
                }
            }
        }
    }
}

private fun loadInternetApps(pm: PackageManager, selfPkg: String): List<InstalledAppInfo> {
    val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.queryIntentActivities(launcherIntent, PackageManager.ResolveInfoFlags.of(0))
    } else {
        @Suppress("DEPRECATION")
        pm.queryIntentActivities(launcherIntent, 0)
    }

    val seen = LinkedHashSet<String>()
    val result = ArrayList<InstalledAppInfo>()
    for (ri in resolveInfos) {
        val pkg = ri.activityInfo?.packageName ?: continue
        if (pkg == selfPkg || !seen.add(pkg)) continue
        val hasInternet = pm.checkPermission(Manifest.permission.INTERNET, pkg) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasInternet) continue
        val label = ri.loadLabel(pm).toString()
        val icon = runCatching { ri.loadIcon(pm) }.getOrNull()
        result.add(InstalledAppInfo(pkg, label, icon))
    }
    return result.sortedBy { it.label.lowercase() }
}
