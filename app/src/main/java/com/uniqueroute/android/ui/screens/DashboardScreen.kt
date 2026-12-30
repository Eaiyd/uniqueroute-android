package com.uniqueroute.android.ui.screens

import android.graphics.drawable.Drawable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.uniqueroute.android.data.ApiTestResult
import com.uniqueroute.android.data.AppConfig
import com.uniqueroute.android.data.EngineSnapshot
import com.uniqueroute.android.data.InstalledAppInfo
import com.uniqueroute.android.data.SelfTestResult
import com.uniqueroute.android.ui.components.StatusHeader
import com.uniqueroute.android.ui.theme.BorderDark
import com.uniqueroute.android.ui.theme.ConnectedGreen
import com.uniqueroute.android.ui.theme.ErrorRed
import com.uniqueroute.android.ui.theme.PrimaryBlue
import com.uniqueroute.android.ui.theme.SurfaceDark
import com.uniqueroute.android.ui.theme.TextMuted
import com.uniqueroute.android.ui.theme.TextPrimary
import com.uniqueroute.android.ui.theme.WarningAmber
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    snapshot: EngineSnapshot,
    config: AppConfig,
    installedApps: List<InstalledAppInfo>,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onRotate: () -> Unit,
    onTogglePackage: (String) -> Unit,
    onRunSelfTest: suspend () -> SelfTestResult,
    onRunApiTest: suspend (String) -> ApiTestResult
) {
    val scope = rememberCoroutineScope()
    var showAppPicker by remember { mutableStateOf(false) }
    var apiTestUrl by remember(config.lastApiTestUrl) { mutableStateOf(config.lastApiTestUrl) }
    var selfTestResult by remember { mutableStateOf<SelfTestResult?>(null) }
    var apiTestResult by remember { mutableStateOf<ApiTestResult?>(null) }
    var runningSelfTest by remember { mutableStateOf(false) }
    var runningApiTest by remember { mutableStateOf(false) }

    val selectedApps = remember(installedApps, config.selectedPackages) {
        installedApps.filter { config.selectedPackages.contains(it.packageName) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        StatusHeader(
            snapshot = snapshot,
            onConnect = onConnect,
            onDisconnect = onDisconnect,
            onRotate = onRotate
        )

        // Target Apps Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = SurfaceDark),
            border = BorderStroke(1.dp, BorderDark)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Apps, contentDescription = null, tint = PrimaryBlue)
                        Spacer(Modifier.width(8.dp))
                        Text("Target Apps", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Text(
                        text = "${config.selectedPackages.size} selected",
                        color = if (config.selectedPackages.isNotEmpty()) ConnectedGreen else WarningAmber,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Spacer(Modifier.height(8.dp))
                if (selectedApps.isEmpty()) {
                    Text(
                        text = "No apps selected yet. Only selected apps route through UniqueRoute — every other app stays untouched.",
                        color = TextMuted,
                        fontSize = 12.sp
                    )
                } else {
                    selectedApps.take(5).forEach { app ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AppIconPreview(app.icon, sizeDp = 28)
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(app.label, color = TextPrimary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(app.packageName, color = TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    if (selectedApps.size > 5) {
                        Text(
                            text = "+${selectedApps.size - 5} more selected",
                            color = TextMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = { showAppPicker = true },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = BorderDark),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("Select Target Apps", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // No-Leak Self-Test Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = SurfaceDark),
            border = BorderStroke(1.dp, BorderDark)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = ConnectedGreen)
                    Spacer(Modifier.width(8.dp))
                    Text("Verify No-Leak Self-Test", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Compares your phone's direct ISP IP vs the active exit IP on 127.0.0.1:${config.localSocksPort}.",
                    color = TextMuted,
                    fontSize = 12.sp
                )
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            runningSelfTest = true
                            selfTestResult = onRunSelfTest()
                            runningSelfTest = false
                        }
                    },
                    enabled = !runningSelfTest,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    if (runningSelfTest) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(if (runningSelfTest) "Checking..." else "Run No-Leak Check")
                }

                selfTestResult?.let { res ->
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background((if (res.passed) ConnectedGreen else ErrorRed).copy(alpha = 0.14f))
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (res.passed) Icons.Default.CheckCircle else Icons.Default.Error,
                            contentDescription = null,
                            tint = if (res.passed) ConnectedGreen else ErrorRed,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "${res.message} (${res.latencyMs}ms)",
                            color = TextPrimary,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }

        // API Test URL Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = SurfaceDark),
            border = BorderStroke(1.dp, BorderDark)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("API Endpoint Tester", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Sends a plain GET request through the active IP and prints HTTP status + latency (no sensitive headers logged).",
                    color = TextMuted,
                    fontSize = 12.sp
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = apiTestUrl,
                    onValueChange = { apiTestUrl = it },
                    label = { Text("HTTPS API Test URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = {
                        scope.launch {
                            runningApiTest = true
                            apiTestResult = onRunApiTest(apiTestUrl)
                            runningApiTest = false
                        }
                    },
                    enabled = !runningApiTest && apiTestUrl.startsWith("http"),
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    if (runningApiTest) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = TextPrimary)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(if (runningApiTest) "Testing..." else "Test Through Active IP")
                }

                apiTestResult?.let { res ->
                    Spacer(Modifier.height(8.dp))
                    val codeColor = when (res.statusCode) {
                        in 200..299 -> ConnectedGreen
                        403, 429 -> WarningAmber
                        else -> ErrorRed
                    }
                    Text(
                        text = if (res.statusCode != null) {
                            "HTTP ${res.statusCode} • ${res.latencyMs} ms"
                        } else {
                            "Error: ${res.error} (${res.latencyMs} ms)"
                        },
                        color = codeColor,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }
    }

    if (showAppPicker) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        var query by remember { mutableStateOf("") }
        var selectedOnly by remember { mutableStateOf(false) }

        val filtered = remember(installedApps, query, selectedOnly, config.selectedPackages) {
            installedApps.filter { app ->
                val matchesSearch = query.isBlank() ||
                    app.label.contains(query, ignoreCase = true) ||
                    app.packageName.contains(query, ignoreCase = true)
                val matchesSel = !selectedOnly || config.selectedPackages.contains(app.packageName)
                matchesSearch && matchesSel
            }
        }

        ModalBottomSheet(
            onDismissRequest = { showAppPicker = false },
            sheetState = sheetState,
            containerColor = SurfaceDark
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.88f)
                    .padding(horizontal = 16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Select Target Apps (${config.selectedPackages.size})",
                        color = TextPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    IconButton(onClick = { showAppPicker = false }) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = TextMuted)
                    }
                }

                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search app name or package...") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = selectedOnly,
                        onClick = { selectedOnly = !selectedOnly },
                        label = { Text("Selected only (${config.selectedPackages.size})") }
                    )
                }

                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    items(filtered, key = { it.packageName }) { app ->
                        val checked = config.selectedPackages.contains(app.packageName)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onTogglePackage(app.packageName) }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AppIconPreview(app.icon, sizeDp = 36)
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(app.label, color = TextPrimary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(app.packageName, color = TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { onTogglePackage(app.packageName) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppIconPreview(drawable: Drawable?, sizeDp: Int) {
    val bmp = remember(drawable) {
        runCatching { drawable?.toBitmap(width = 72, height = 72)?.asImageBitmap() }.getOrNull()
    }
    if (bmp != null) {
        Image(
            bitmap = bmp,
            contentDescription = null,
            modifier = Modifier
                .size(sizeDp.dp)
                .clip(RoundedCornerShape(8.dp))
        )
    } else {
        Box(
            modifier = Modifier
                .size(sizeDp.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(BorderDark),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Default.Apps, contentDescription = null, tint = TextMuted, modifier = Modifier.size((sizeDp * 0.6f).dp))
        }
    }
}
