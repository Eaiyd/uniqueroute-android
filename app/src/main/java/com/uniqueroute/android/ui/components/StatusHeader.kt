package com.uniqueroute.android.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.uniqueroute.android.data.ConnectionState
import com.uniqueroute.android.data.EngineSnapshot
import com.uniqueroute.android.ui.theme.BorderDark
import com.uniqueroute.android.ui.theme.ConnectedGreen
import com.uniqueroute.android.ui.theme.ErrorRed
import com.uniqueroute.android.ui.theme.PrimaryBlue
import com.uniqueroute.android.ui.theme.SurfaceDark
import com.uniqueroute.android.ui.theme.TextMuted
import com.uniqueroute.android.ui.theme.TextPrimary
import com.uniqueroute.android.ui.theme.WarningAmber

@Composable
fun StatusHeader(
    snapshot: EngineSnapshot,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onRotate: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val statusColor = when (snapshot.state) {
        ConnectionState.CONNECTED -> ConnectedGreen
        ConnectionState.CONNECTING, ConnectionState.ROTATING -> WarningAmber
        ConnectionState.ERROR, ConnectionState.REVOKED, ConnectionState.DISCONNECTED -> ErrorRed
    }
    val isActive = snapshot.state == ConnectionState.CONNECTED ||
        snapshot.state == ConnectionState.CONNECTING ||
        snapshot.state == ConnectionState.ROTATING

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = SurfaceDark),
        border = BorderStroke(1.dp, BorderDark)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            // Top pills row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(statusColor.copy(alpha = 0.16f))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(statusColor)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = snapshot.state.label,
                        color = statusColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    snapshot.activeSource?.let { src ->
                        BadgePill(src.label, PrimaryBlue)
                    }
                    if (snapshot.activeLatencyMs > 0) {
                        BadgePill("${snapshot.activeLatencyMs} ms", TextMuted)
                    }
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(ConnectedGreen.copy(alpha = 0.14f))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shield,
                            contentDescription = null,
                            tint = ConnectedGreen,
                            modifier = Modifier.size(12.dp)
                        )
                        Spacer(Modifier.width(3.dp))
                        Text("Kill-Switch", color = ConnectedGreen, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // Exit IP display + Copy
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "ACTIVE EXIT IP",
                        color = TextMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = snapshot.activeExitIp ?: "— . — . — . —",
                        color = if (snapshot.activeExitIp != null) TextPrimary else TextMuted,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                }
                IconButton(
                    onClick = {
                        val ip = snapshot.activeExitIp ?: return@IconButton
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Exit IP", ip))
                        Toast.makeText(context, "Copied $ip", Toast.LENGTH_SHORT).show()
                    },
                    enabled = snapshot.activeExitIp != null
                ) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = "Copy IP",
                        tint = if (snapshot.activeExitIp != null) TextPrimary else TextMuted
                    )
                }
            }

            Text(
                text = snapshot.statusDetail,
                color = TextMuted,
                fontSize = 12.sp
            )

            Spacer(Modifier.height(14.dp))

            // Primary Action Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = { if (isActive) onDisconnect() else onConnect() },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isActive) ErrorRed else PrimaryBlue
                    ),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.PowerSettingsNew,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (isActive) "Disconnect" else "Connect",
                        fontWeight = FontWeight.SemiBold
                    )
                }

                OutlinedButton(
                    onClick = onRotate,
                    enabled = snapshot.state == ConnectionState.CONNECTED || snapshot.state == ConnectionState.ERROR,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, BorderDark)
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Refresh IP", fontWeight = FontWeight.SemiBold)
                }
            }

            Spacer(Modifier.height(14.dp))

            // Counters Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                CounterChip("Used IPs", snapshot.usedCount.toString(), TextPrimary, Modifier.weight(1f))
                CounterChip("Warm Queue", snapshot.warmQueueCount.toString(), ConnectedGreen, Modifier.weight(1f))
                CounterChip("Skipped", snapshot.skippedCount.toString(), WarningAmber, Modifier.weight(1f))
                CounterChip("Raw Pool", snapshot.rawPoolCount.toString(), PrimaryBlue, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun BadgePill(label: String, color: Color) {
    Text(
        text = label,
        color = color,
        fontSize = 10.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    )
}

@Composable
private fun CounterChip(label: String, value: String, valueColor: Color, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = value,
            color = valueColor,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace
        )
        Text(
            text = label,
            color = TextMuted,
            fontSize = 10.sp
        )
    }
}
