package com.ghostesp.companion.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.ghostesp.companion.data.RssiSample

/**
 * Minimal RSSI sparkline. Plots samples left-to-right across the canvas,
 * clamping into [minDb, maxDb]. Faint guide lines at -50, -70, -85 give the
 * eye a reference for "strong / usable / weak" without needing a y-axis.
 */
@Composable
fun RssiSparkline(
    samples: List<RssiSample>,
    modifier: Modifier = Modifier,
    minDb: Int = -100,
    maxDb: Int = -30,
) {
    val lineColor = MaterialTheme.colorScheme.primary
    val markerColor = MaterialTheme.colorScheme.secondary
    val guideColor = MaterialTheme.colorScheme.onSurface

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height

        // Guide lines
        val range = (maxDb - minDb).toFloat().coerceAtLeast(1f)
        listOf(-50, -70, -85).forEach { v ->
            val y = h - ((v - minDb) / range) * h
            drawLine(
                color = guideColor,
                start = Offset(0f, y),
                end = Offset(w, y),
                strokeWidth = 1.dp.toPx(),
                alpha = 0.18f,
            )
        }

        if (samples.isEmpty()) return@Canvas

        val n = samples.size
        val step = if (n > 1) w / (n - 1) else 0f
        val path = Path()

        samples.forEachIndexed { i, s ->
            val x = i * step
            val clamped = s.rssi.coerceIn(minDb, maxDb)
            val y = h - ((clamped - minDb).toFloat() / range) * h
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path = path, color = lineColor, style = Stroke(width = 2.dp.toPx()))

        // Latest marker
        val last = samples.last()
        val lx = (n - 1) * step
        val ly = h - ((last.rssi.coerceIn(minDb, maxDb) - minDb).toFloat() / range) * h
        drawCircle(color = markerColor, center = Offset(lx, ly), radius = 3.dp.toPx())
        drawCircle(
            color = Color.White,
            center = Offset(lx, ly),
            radius = 1.5.dp.toPx(),
            alpha = 0.9f,
        )
    }
}
