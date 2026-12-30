package com.uniqueroute.android.ui.screens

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.uniqueroute.android.data.IpRecordStatus
import com.uniqueroute.android.data.UsedIpRecord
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
fun UsedIpsScreen(
    records: List<UsedIpRecord>,
    onExportTxt: () -> Unit,
    onExportCsv: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm:ss", Locale.US) }

    val filtered = remember(records, query) {
        if (query.isBlank()) records
        else records.filter {
            it.ip.contains(query, ignoreCase = true) ||
                it.source.contains(query, ignoreCase = true) ||
                it.status.label.contains(query, ignoreCase = true)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Used IPs (${records.size})", color = TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onExportTxt) { Text("TXT", fontSize = 12.sp) }
                OutlinedButton(onClick = onExportCsv) { Text("CSV", fontSize = 12.sp) }
            }
        }

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Search IP, source, or status...") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        if (filtered.isEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                border = BorderStroke(1.dp, BorderDark)
            ) {
                Text(
                    text = "No IP records yet. Once you connect, every used, skipped, or blocked IP is logged permanently here.",
                    color = TextMuted,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(16.dp)
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(filtered) { r ->
                    val statusColor = when (r.status) {
                        IpRecordStatus.USED -> ConnectedGreen
                        IpRecordStatus.MANUAL_SKIP, IpRecordStatus.DUPLICATE_SKIPPED -> WarningAmber
                        IpRecordStatus.DEAD, IpRecordStatus.SELF_IP_BLOCKED -> ErrorRed
                    }
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                        border = BorderStroke(1.dp, BorderDark)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = r.ip,
                                    color = TextPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = "${fmt.format(Date(r.timestampMs))} • ${r.source}${if (r.latencyMs > 0) " • ${r.latencyMs}ms" else ""}",
                                    color = TextMuted,
                                    fontSize = 11.sp
                                )
                            }
                            Text(
                                text = r.status.label,
                                color = statusColor,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(statusColor.copy(alpha = 0.14f))
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
