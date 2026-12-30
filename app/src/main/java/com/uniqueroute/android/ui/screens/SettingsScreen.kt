package com.uniqueroute.android.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.uniqueroute.android.data.AppConfig
import com.uniqueroute.android.ui.theme.BorderDark
import com.uniqueroute.android.ui.theme.ErrorRed
import com.uniqueroute.android.ui.theme.PrimaryBlue
import com.uniqueroute.android.ui.theme.SurfaceDark
import com.uniqueroute.android.ui.theme.TextMuted
import com.uniqueroute.android.ui.theme.TextPrimary

@Composable
fun SettingsScreen(
    config: AppConfig,
    onUpdateConfig: ((AppConfig) -> AppConfig) -> Unit,
    onRefreshFeedsNow: () -> Unit,
    onExportUsedIpsTxt: () -> Unit,
    onClearUnusedCache: () -> Unit,
    onClearUsedIpsConfirmed: () -> Unit
) {
    var socksFeedsText by remember(config.socks5FeedUrls) {
        mutableStateOf(config.socks5FeedUrls.joinToString("\n"))
    }
    var httpFeedsText by remember(config.httpFeedUrls) {
        mutableStateOf(config.httpFeedUrls.joinToString("\n"))
    }
    var confirmClearStep by remember { mutableStateOf(0) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Sources & Settings", color = TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)

        // Sources Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = SurfaceDark),
            border = BorderStroke(1.dp, BorderDark)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("IP Sources", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                ToggleRow("Tor ExitNodes Pinning", "Walks live Tor exit fingerprints with StrictNodes=1", config.enableTor) { v ->
                    onUpdateConfig { it.copy(enableTor = v) }
                }
                ToggleRow("Free SOCKS5 Feeds", "Auto-scrape & verify public SOCKS5 proxy lists", config.enableSocks5Feeds) { v ->
                    onUpdateConfig { it.copy(enableSocks5Feeds = v) }
                }
                ToggleRow("Free HTTP/HTTPS Feeds", "Auto-scrape & verify public HTTP CONNECT proxies", config.enableHttpFeeds) { v ->
                    onUpdateConfig { it.copy(enableHttpFeeds = v) }
                }

                OutlinedTextField(
                    value = socksFeedsText,
                    onValueChange = { socksFeedsText = it },
                    label = { Text("SOCKS5 Feed URLs (one per line)") },
                    minLines = 2,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = httpFeedsText,
                    onValueChange = { httpFeedsText = it },
                    label = { Text("HTTP Feed URLs (one per line)") },
                    minLines = 2,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = {
                            val s5 = socksFeedsText.lines().map { it.trim() }.filter { it.startsWith("http") }
                            val ht = httpFeedsText.lines().map { it.trim() }.filter { it.startsWith("http") }
                            onUpdateConfig {
                                it.copy(
                                    socks5FeedUrls = if (s5.isEmpty()) AppConfig.DEFAULT_SOCKS5_FEEDS else s5,
                                    httpFeedUrls = if (ht.isEmpty()) AppConfig.DEFAULT_HTTP_FEEDS else ht
                                )
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Save URLs")
                    }
                    Button(
                        onClick = onRefreshFeedsNow,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue)
                    ) {
                        Text("Refresh Feeds")
                    }
                }
            }
        }

        // Ports & Tuning Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = SurfaceDark),
            border = BorderStroke(1.dp, BorderDark)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Ports & Performance", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PortField("Local SOCKS5", config.localSocksPort, Modifier.weight(1f)) { p ->
                        onUpdateConfig { it.copy(localSocksPort = p) }
                    }
                    PortField("Tor SOCKS", config.torSocksPort, Modifier.weight(1f)) { p ->
                        onUpdateConfig { it.copy(torSocksPort = p) }
                    }
                    PortField("Tor Control", config.torControlPort, Modifier.weight(1f)) { p ->
                        onUpdateConfig { it.copy(torControlPort = p) }
                    }
                }

                SliderSetting("Check timeout: ${config.checkTimeoutSeconds}s", config.checkTimeoutSeconds.toFloat(), 2f..20f) { v ->
                    onUpdateConfig { it.copy(checkTimeoutSeconds = v.toInt()) }
                }
                SliderSetting("Max concurrent checks: ${config.maxConcurrentChecks}", config.maxConcurrentChecks.toFloat(), 2f..20f) { v ->
                    onUpdateConfig { it.copy(maxConcurrentChecks = v.toInt()) }
                }
                SliderSetting("Warm Pool target: ${config.warmPoolTarget}", config.warmPoolTarget.toFloat(), 1f..15f) { v ->
                    onUpdateConfig { it.copy(warmPoolTarget = v.toInt()) }
                }
                SliderSetting("Max auto-retries: ${config.maxAutoRetries}", config.maxAutoRetries.toFloat(), 5f..150f) { v ->
                    onUpdateConfig { it.copy(maxAutoRetries = v.toInt()) }
                }

                ToggleRow("Low-RAM mode (4 GB phones)", "Shrinks hev-socks5-tunnel buffers & session limit", config.lowRamMode) { v ->
                    onUpdateConfig { it.copy(lowRamMode = v) }
                }
            }
        }

        // Data Management Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = SurfaceDark),
            border = BorderStroke(1.dp, BorderDark)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Data & History", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Button(
                    onClick = onExportUsedIpsTxt,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue)
                ) {
                    Text("Export used_ips.txt")
                }
                OutlinedButton(
                    onClick = onClearUnusedCache,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Clear Unused Proxy Cache")
                }
                OutlinedButton(
                    onClick = { confirmClearStep = 1 },
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, ErrorRed)
                ) {
                    Text("Reset used_ips.txt History...", color = ErrorRed)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }

    if (confirmClearStep == 1) {
        AlertDialog(
            onDismissRequest = { confirmClearStep = 0 },
            containerColor = SurfaceDark,
            title = { Text("Reset Used IP History?", color = TextPrimary) },
            text = { Text("This deletes used_ips.txt and allows previously used IPs to be reused. Are you sure?", color = TextMuted) },
            confirmButton = {
                TextButton(onClick = { confirmClearStep = 2 }) { Text("Continue", color = ErrorRed) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearStep = 0 }) { Text("Cancel") }
            }
        )
    } else if (confirmClearStep == 2) {
        AlertDialog(
            onDismissRequest = { confirmClearStep = 0 },
            containerColor = SurfaceDark,
            title = { Text("Final Confirmation", color = ErrorRed) },
            text = { Text("Confirm permanently erasing all recorded IPs from used_ips.txt and used_ips_log.jsonl.", color = TextMuted) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClearStep = 0
                    onClearUsedIpsConfirmed()
                }) { Text("Erase Forever", color = ErrorRed, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearStep = 0 }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun ToggleRow(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = TextMuted, fontSize = 11.sp)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun PortField(label: String, value: Int, modifier: Modifier = Modifier, onChanged: (Int) -> Unit) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    OutlinedTextField(
        value = text,
        onValueChange = { s ->
            text = s.filter { it.isDigit() }.take(5)
            text.toIntOrNull()?.takeIf { it in 1024..65535 }?.let(onChanged)
        },
        label = { Text(label, fontSize = 10.sp) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier
    )
}

@Composable
private fun SliderSetting(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onChanged: (Float) -> Unit) {
    Column {
        Text(label, color = TextPrimary, fontSize = 12.sp)
        Slider(value = value, onValueChange = onChanged, valueRange = range)
    }
}
