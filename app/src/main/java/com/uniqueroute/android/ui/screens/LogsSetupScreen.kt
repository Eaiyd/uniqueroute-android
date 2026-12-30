package com.uniqueroute.android.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.uniqueroute.android.data.LogEntry
import com.uniqueroute.android.data.LogLevel
import com.uniqueroute.android.ui.theme.BorderDark
import com.uniqueroute.android.ui.theme.ConnectedGreen
import com.uniqueroute.android.ui.theme.ErrorRed
import com.uniqueroute.android.ui.theme.PrimaryBlue
import com.uniqueroute.android.ui.theme.SurfaceDark
import com.uniqueroute.android.ui.theme.TextMuted
import com.uniqueroute.android.ui.theme.TextPrimary
import com.uniqueroute.android.ui.theme.WarningAmber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LogsSetupScreen(
    logs: List<LogEntry>,
    vpnReady: Boolean,
    notifReady: Boolean,
    batteryExempt: Boolean,
    torBinReady: Boolean,
    hevReady: Boolean,
    selectedAppsCount: Int,
    onRequestVpn: () -> Unit,
    onRequestNotif: () -> Unit,
    onRequestBattery: () -> Unit,
    onGoToAppsTab: () -> Unit,
    onClearLogs: () -> Unit,
    onExportLogs: () -> Unit
) {
    val context = LocalContext.current
    val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("Logs & Setup", color = TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }

        // Readiness Checklist
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                border = BorderStroke(1.dp, BorderDark)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Readiness Checklist", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    ChecklistRow("VPN Permission", vpnReady, "Grant", onRequestVpn)
                    ChecklistRow("Notification Permission", notifReady, "Allow", onRequestNotif)
                    ChecklistRow("Battery Optimization Exempt", batteryExempt, "Exempt", onRequestBattery)
                    ChecklistRow("Tor Binary (libtor.so)", torBinReady, null, null)
                    ChecklistRow("hev-socks5-tunnel Native Lib", hevReady, null, null)
                    ChecklistRow("Selected Apps ($selectedAppsCount)", selectedAppsCount > 0, "Pick", onGoToAppsTab)
                }
            }
        }

        // Honest Limitations & OEM Tips
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = WarningAmber.copy(alpha = 0.08f)),
                border = BorderStroke(1.dp, WarningAmber.copy(alpha = 0.4f))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Security Notes & HiOS/OEM Survival", color = WarningAmber, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text("• Use HTTPS API endpoints only — free public proxies can inspect plain HTTP traffic.", color = TextPrimary, fontSize = 12.sp)
                    Text("• Apps with built-in DoH/QUIC may bypass port-53 mapped DNS rules.", color = TextPrimary, fontSize = 12.sp)
                    Text("• Free/Tor IPs can still return HTTP 403/429 if shared; tap Refresh IP from the Quick Settings tile.", color = TextPrimary, fontSize = 12.sp)
                    Text("• Tecno HiOS / Xiaomi / Oppo / Samsung: disable Battery Optimization, allow Auto-Start, and lock UniqueRoute in Recents so Android doesn't kill Tor or the VPN tunnel.", color = TextMuted, fontSize = 11.sp)
                }
            }
        }

        // Live Log Controls
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Live Logs (${logs.size})", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = {
                        val txt = logs.reversed().joinToString("\n") {
                            "[${fmt.format(Date(it.timestampMs))}] [${it.level.tag}] [${it.component}] ${it.message}"
                        }
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("UniqueRoute Logs", txt))
                        Toast.makeText(context, "Copied logs", Toast.LENGTH_SHORT).show()
                    }) { Text("Copy", fontSize = 11.sp) }
                    OutlinedButton(onClick = onExportLogs) { Text("Export", fontSize = 11.sp) }
                    TextButton(onClick = onClearLogs) { Text("Clear", fontSize = 11.sp, color = ErrorRed) }
                }
            }
        }

        items(logs, key = { it.id }) { entry ->
            val color = when (entry.level) {
                LogLevel.SUCCESS -> ConnectedGreen
                LogLevel.WARN -> WarningAmber
                LogLevel.ERROR -> ErrorRed
                LogLevel.INFO -> PrimaryBlue
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(SurfaceDark)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.Top
            ) {
                Text(
                    text = "${fmt.format(Date(entry.timestampMs))} [${entry.component}] ",
                    color = color,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = entry.message,
                    color = TextPrimary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }

        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun ChecklistRow(label: String, ready: Boolean, actionLabel: String?, onAction: (() -> Unit)?) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
            Icon(
                imageVector = if (ready) Icons.Default.CheckCircle else Icons.Default.Warning,
                contentDescription = null,
                tint = if (ready) ConnectedGreen else WarningAmber,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(label, color = TextPrimary, fontSize = 13.sp)
        }
        if (!ready && actionLabel != null && onAction != null) {
            TextButton(onClick = onAction) {
                Text(actionLabel, color = PrimaryBlue, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
