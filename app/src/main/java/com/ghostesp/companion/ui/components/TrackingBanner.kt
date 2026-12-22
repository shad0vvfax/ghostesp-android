package com.ghostesp.companion.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ghostesp.companion.data.TrackingKind
import com.ghostesp.companion.vm.GhostViewModel

@Composable
fun TrackingBanner(
    vm: GhostViewModel,
    accept: Set<TrackingKind>,
    modifier: Modifier = Modifier,
) {
    val tracking by vm.tracking.collectAsState()
    val samples by vm.rssiSamples.collectAsState()
    val target = tracking?.takeIf { it.kind in accept } ?: return

    val last = samples.lastOrNull()?.rssi
    val min = samples.minOfOrNull { it.rssi }
    val max = samples.maxOfOrNull { it.rssi }
    val avg = samples.takeLast(30).map { it.rssi }.takeIf { it.isNotEmpty() }?.average()

    Card(
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
        ),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = target.label,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    target.subLabel?.takeIf { it.isNotBlank() }?.let {
                        Text(
                            text = it,
                            style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
                TextButton(onClick = { vm.stopTracking() }) {
                    Icon(Icons.Default.Stop, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Stop")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = last?.let { "$it" } ?: "—",
                    style = TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                )
                Text(
                    text = " dBm",
                    style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp),
                    modifier = Modifier.padding(start = 2.dp, top = 8.dp),
                )
                Spacer(modifier = Modifier.width(16.dp))
                RssiSparkline(
                    samples = samples,
                    modifier = Modifier.weight(1f).height(48.dp),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                StatLabel("min", min)
                StatLabel("avg", avg?.toInt())
                StatLabel("max", max)
                Spacer(Modifier.weight(1f))
                StatLabel("n", samples.size, suffix = "")
            }
        }
    }
}

@Composable
private fun StatLabel(label: String, value: Int?, suffix: String = " dBm") {
    Row {
        Text(
            text = "$label ",
            style = TextStyle(fontSize = 11.sp),
            color = MaterialTheme.colorScheme.onSecondaryContainer,
        )
        Text(
            text = (value?.toString() ?: "—") + suffix,
            style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
        )
    }
}
