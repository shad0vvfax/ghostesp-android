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
import com.ghostesp.companion.data.GpsFix
import com.ghostesp.companion.data.ObservationKind
import com.ghostesp.companion.data.WardriveObservation
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/**
 * Local-tangent-plane projection scatter plot.
 *
 * - Grey polyline: GPS trail (the path you walked / drove).
 * - Blue marker (hollow): current GPS fix.
 * - Coloured dots: observations, hue mapped from RSSI (green strong, red weak);
 *   shape distinguishes Wi-Fi APs (filled circle) from BLE (filled square).
 *
 * Bounding box is recomputed every frame from the union of trail + obs, with
 * a small padding so markers don't sit on the edge.
 */
@Composable
fun WardriveMap(
    trail: List<GpsFix>,
    observations: Collection<WardriveObservation>,
    currentFix: GpsFix?,
    modifier: Modifier = Modifier,
) {
    val trailColor = MaterialTheme.colorScheme.onSurfaceVariant
    val fixColor = MaterialTheme.colorScheme.primary

    Canvas(modifier = modifier) {
        if (trail.isEmpty() && observations.isEmpty()) return@Canvas

        val lats = trail.map { it.lat } + observations.map { it.lat } + listOfNotNull(currentFix?.lat)
        val lons = trail.map { it.lon } + observations.map { it.lon } + listOfNotNull(currentFix?.lon)
        if (lats.isEmpty() || lons.isEmpty()) return@Canvas

        val lat0 = (lats.max() + lats.min()) / 2
        val lon0 = (lons.max() + lons.min()) / 2
        val cosLat0 = cos(Math.toRadians(lat0))

        fun project(lat: Double, lon: Double): Pair<Double, Double> =
            ((lon - lon0) * cosLat0) to -(lat - lat0)

        val xs = (trail.map { project(it.lat, it.lon).first } +
            observations.map { project(it.lat, it.lon).first } +
            listOfNotNull(currentFix?.let { project(it.lat, it.lon).first }))
        val ys = (trail.map { project(it.lat, it.lon).second } +
            observations.map { project(it.lat, it.lon).second } +
            listOfNotNull(currentFix?.let { project(it.lat, it.lon).second }))

        val minX = xs.min(); val maxX = xs.max()
        val minY = ys.min(); val maxY = ys.max()
        val rangeX = max(maxX - minX, 1e-7)
        val rangeY = max(maxY - minY, 1e-7)
        val pad = 24f
        val wUse = size.width - 2 * pad
        val hUse = size.height - 2 * pad
        val scale = min(wUse / rangeX, hUse / rangeY).toFloat()
        val offX = (size.width - rangeX.toFloat() * scale) / 2f - minX.toFloat() * scale
        val offY = (size.height - rangeY.toFloat() * scale) / 2f - minY.toFloat() * scale

        fun toCanvas(lat: Double, lon: Double): Offset {
            val (x, y) = project(lat, lon)
            return Offset(offX + x.toFloat() * scale, offY + y.toFloat() * scale)
        }

        // Trail
        if (trail.size > 1) {
            val path = Path()
            trail.forEachIndexed { i, fix ->
                val p = toCanvas(fix.lat, fix.lon)
                if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
            }
            drawPath(path = path, color = trailColor, alpha = 0.5f, style = Stroke(width = 2.dp.toPx()))
        }

        // Observations
        observations.forEach { obs ->
            val p = toCanvas(obs.lat, obs.lon)
            val c = rssiToColor(obs.rssi)
            when (obs.kind) {
                ObservationKind.Ble -> {
                    val s = 4.5.dp.toPx()
                    drawRect(
                        color = c,
                        topLeft = Offset(p.x - s, p.y - s),
                        size = androidx.compose.ui.geometry.Size(s * 2, s * 2),
                    )
                }
                else -> {
                    drawCircle(color = c, center = p, radius = 4.dp.toPx())
                }
            }
        }

        // Current fix
        currentFix?.let { fix ->
            val p = toCanvas(fix.lat, fix.lon)
            drawCircle(color = fixColor, center = p, radius = 7.dp.toPx(), alpha = 0.25f)
            drawCircle(color = fixColor, center = p, radius = 3.5.dp.toPx())
            drawCircle(color = Color.White, center = p, radius = 1.5.dp.toPx())
        }
    }
}

private fun rssiToColor(rssi: Int?): Color {
    if (rssi == null) return Color(0xFF9E9E9E)
    // Map [-90, -40] → [0, 1], weak → strong.
    val t = ((rssi + 90f) / 50f).coerceIn(0f, 1f)
    // Red (weak) → yellow (mid) → green (strong)
    val r = if (t < 0.5f) 255 else (255 * (1 - (t - 0.5f) * 2)).toInt().coerceIn(0, 255)
    val g = if (t < 0.5f) (255 * (t * 2)).toInt().coerceIn(0, 255) else 220
    return Color(r, g, 40)
}
