package com.ghostesp.companion.ui.components

import android.content.Context
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.Canvas as AndroidCanvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.ghostesp.companion.data.GpsFix
import com.ghostesp.companion.data.ObservationKind
import com.ghostesp.companion.data.WardriveObservation
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Overlay
import org.osmdroid.views.overlay.Polyline

/**
 * Wardrive map backed by OpenStreetMap tiles (osmdroid).
 *
 * Draws:
 * - GPS trail as a grey polyline
 * - Wi-Fi APs as filled circles, BLE as filled squares, hue by RSSI
 * - Current GPS fix as a halo + dot
 *
 * The map auto-fits to the union of trail + observations the first time it
 * sees data; after that it preserves user pan/zoom so the user can explore.
 */
@Composable
fun WardriveMap(
    trail: List<GpsFix>,
    observations: Collection<WardriveObservation>,
    currentFix: GpsFix?,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()
    val primary = MaterialTheme.colorScheme.primary.toArgb()

    // Initialise osmdroid once per process. Must be done before MapView is
    // inflated; uses app-private files dir for its tile cache.
    remember {
        val cfg = Configuration.getInstance()
        cfg.load(ctx.applicationContext, ctx.applicationContext.getSharedPreferences("osmdroid", Context.MODE_PRIVATE))
        // osmdroid requires a unique UA string -- our package name is fine.
        cfg.userAgentValue = ctx.packageName
        Unit
    }

    val mapView = remember {
        MapView(ctx).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            isTilesScaledToDpi = true
            minZoomLevel = 2.0
            maxZoomLevel = 20.0
            controller.setZoom(15.0)
            // Show something sensible before GPS arrives (continental US).
            controller.setCenter(GeoPoint(39.5, -98.35))
        }
    }

    val autoFitted = remember { mutableStateOf(false) }

    AndroidView(
        modifier = modifier,
        factory = { mapView },
        update = { view ->
            view.overlays.clear()

            if (trail.size > 1) {
                val poly = Polyline(view).apply {
                    outlinePaint.color = onSurfaceVariant
                    outlinePaint.alpha = 160
                    outlinePaint.strokeWidth = 4f
                    setPoints(trail.map { GeoPoint(it.lat, it.lon) })
                }
                view.overlays.add(poly)
            }
            view.overlays.add(ObservationsOverlay(observations, currentFix, primary))

            // One-time auto-fit: the first update that actually has data
            // zooms + centers to show everything. After that the user owns
            // the camera and we never move it.
            if (!autoFitted.value && view.width > 0 && view.height > 0) {
                val lats = trail.map { it.lat } + observations.map { it.lat } +
                    listOfNotNull(currentFix?.lat)
                val lons = trail.map { it.lon } + observations.map { it.lon } +
                    listOfNotNull(currentFix?.lon)
                if (lats.isNotEmpty()) {
                    autoFitted.value = true
                    val bb = BoundingBox(
                        lats.max(), lons.max(),
                        lats.min(), lons.min(),
                    )
                    view.post {
                        if (lats.size == 1) {
                            view.controller.setZoom(17.0)
                            view.controller.setCenter(GeoPoint(lats.first(), lons.first()))
                        } else {
                            view.zoomToBoundingBox(bb, false, 80)
                        }
                    }
                }
            }

            view.invalidate()
        },
    )

    // Lifecycle: osmdroid wants onResume / onPause to drive its tile loader.
    LaunchedEffect(mapView) {
        mapView.onResume()
    }
}

private class ObservationsOverlay(
    private val observations: Collection<WardriveObservation>,
    private val currentFix: GpsFix?,
    private val fixColor: Int,
) : Overlay() {
    private val wifiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val blePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val fixHalo = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val fixDot = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val fixInner = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = AndroidColor.WHITE
    }

    override fun draw(canvas: AndroidCanvas, mapView: MapView, shadow: Boolean) {
        if (shadow) return
        val proj = mapView.projection
        val reusable = android.graphics.Point()

        val dotR = mapView.context.resources.displayMetrics.density * 4f
        val sqS = mapView.context.resources.displayMetrics.density * 4.5f

        observations.forEach { obs ->
            proj.toPixels(GeoPoint(obs.lat, obs.lon), reusable)
            val color = rssiToArgb(obs.rssi)
            when (obs.kind) {
                ObservationKind.Ble -> {
                    blePaint.color = color
                    canvas.drawRect(
                        reusable.x - sqS, reusable.y - sqS,
                        reusable.x + sqS, reusable.y + sqS,
                        blePaint,
                    )
                }
                else -> {
                    wifiPaint.color = color
                    canvas.drawCircle(reusable.x.toFloat(), reusable.y.toFloat(), dotR, wifiPaint)
                }
            }
        }

        currentFix?.let { fix ->
            proj.toPixels(GeoPoint(fix.lat, fix.lon), reusable)
            val r = mapView.context.resources.displayMetrics.density
            fixHalo.color = (fixColor and 0x00FFFFFF) or 0x40000000
            canvas.drawCircle(reusable.x.toFloat(), reusable.y.toFloat(), 7f * r, fixHalo)
            fixDot.color = fixColor
            canvas.drawCircle(reusable.x.toFloat(), reusable.y.toFloat(), 3.5f * r, fixDot)
            canvas.drawCircle(reusable.x.toFloat(), reusable.y.toFloat(), 1.5f * r, fixInner)
        }
    }
}

private fun rssiToArgb(rssi: Int?): Int {
    if (rssi == null) return AndroidColor.rgb(158, 158, 158)
    val t = ((rssi + 90f) / 50f).coerceIn(0f, 1f)
    val r = if (t < 0.5f) 255 else (255 * (1 - (t - 0.5f) * 2)).toInt().coerceIn(0, 255)
    val g = if (t < 0.5f) (255 * (t * 2)).toInt().coerceIn(0, 255) else 220
    return AndroidColor.rgb(r, g, 40)
}
