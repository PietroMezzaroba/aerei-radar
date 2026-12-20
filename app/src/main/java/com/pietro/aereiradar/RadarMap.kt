package com.pietro.aereiradar

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.PathParser
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

private const val ONLINE_STYLE = "https://tiles.openfreemap.org/styles/dark"
private const val OFFLINE_STYLE = "asset://offline.json"

/** Lets the rest of the interface move the map. */
class MapController {
    internal var map: MapLibreMap? = null
    fun flyTo(lat: Double, lon: Double, minZoom: Double) {
        val m = map ?: return
        m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(lat, lon), maxOf(m.cameraPosition.zoom, minZoom)), 700)
    }
}

@Composable
fun RadarMap(
    controller: MapController,
    state: RadarState,
    me: Position?,
    start: Position?,
    selected: String?,
    onSelect: (String?) -> Unit,
    bottomInset: Dp,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val select by rememberUpdatedState(onSelect)
    var style by remember { mutableStateOf<Style?>(null) }
    var ready by remember { mutableStateOf<MapLibreMap?>(null) }
    var online by remember { mutableStateOf(isOnline(context)) }
    var shown by remember { mutableStateOf<Boolean?>(null) }

    val view = remember {
        MapLibre.getInstance(context)
        val options = MapLibreMapOptions.createFromAttributes(context)
            .foregroundLoadColor(0xFF0B1118.toInt())
            .camera(
                CameraPosition.Builder()
                    .target(start?.let { LatLng(it.lat, it.lon) } ?: LatLng(42.6, 12.5))
                    .zoom(if (start != null) 7.5 else 4.8)
                    .build()
            )
            .rotateGesturesEnabled(false)
            .tiltGesturesEnabled(false)
            .logoEnabled(false)
            .compassEnabled(false)
            .attributionGravity(Gravity.BOTTOM or Gravity.END)
            .attributionTintColor(0xFF7F8C99.toInt())
        MapView(context, options).apply {
            onCreate(null)
            getMapAsync { map ->
                controller.map = map
                ready = map
                // Connected, but the map server does not answer: use the built-in map until the network changes
                addOnDidFailLoadingMapListener { online = false }
                map.addOnMapClickListener { at ->
                    val p = map.projection.toScreenLocation(at)
                    val r = 22 * resources.displayMetrics.density
                    val hit = map.queryRenderedFeatures(RectF(p.x - r, p.y - r, p.x + r, p.y + r), "planes")
                        .minByOrNull { f ->
                            val g = f.geometry() as Point
                            val q = map.projection.toScreenLocation(LatLng(g.latitude(), g.longitude()))
                            (q.x - p.x) * (q.x - p.x) + (q.y - p.y) * (q.y - p.y)
                        }
                    select(hit?.getStringProperty("hex"))
                    true
                }
            }
        }
    }

    DisposableEffect(Unit) {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val main = Handler(Looper.getMainLooper())
        val callback = object : ConnectivityManager.NetworkCallback() {
            private var blocked = false
            override fun onCapabilitiesChanged(n: Network, c: NetworkCapabilities) {
                online = !blocked && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            }
            override fun onBlockedStatusChanged(n: Network, isBlocked: Boolean) {
                blocked = isBlocked
                online = !isBlocked && isOnline(context)
            }
            override fun onLost(n: Network) { online = false }
        }
        cm.registerDefaultNetworkCallback(callback, main)
        onDispose { cm.unregisterNetworkCallback(callback) }
    }
    LaunchedEffect(ready, online) {
        val map = ready ?: return@LaunchedEffect
        if (shown == online) return@LaunchedEffect
        if (shown != null) delay(3000)   // a weak signal comes and goes: do not swap maps every time
        shown = online
        style = null
        val detailed = online
        map.setStyle(Style.Builder().fromUri(if (detailed) ONLINE_STYLE else OFFLINE_STYLE)) { s ->
            if (detailed) localise(s)
            addLayers(context, s, if (detailed) "Noto Sans Bold" else "NotoSans-Bold")
            style = s
        }
    }

    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> view.onStart()
                Lifecycle.Event.ON_RESUME -> view.onResume()
                Lifecycle.Event.ON_PAUSE -> view.onPause()
                Lifecycle.Event.ON_STOP -> view.onStop()
                else -> {}
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            controller.map = null
            view.onDestroy()
        }
    }

    AndroidView({ view }, modifier.fillMaxSize())

    val bottomPx = with(LocalDensity.current) { (bottomInset + 8.dp).roundToPx() }
    LaunchedEffect(style, bottomPx) {
        controller.map?.uiSettings?.setAttributionMargins(0, 0, bottomPx / 8, bottomPx)
    }

    LaunchedEffect(style, state.aircraft, selected) {
        // Built off the interface thread, or every update costs a few dropped frames
        val (planes, trails) = withContext(Dispatchers.Default) {
            planes(state.aircraft, selected) to trails(state.trails, state.aircraft, selected)
        }
        val s = style?.takeIf { it.isFullyLoaded } ?: return@LaunchedEffect
        s.getSourceAs<GeoJsonSource>("planes")?.setGeoJson(planes)
        s.getSourceAs<GeoJsonSource>("plane-labels")?.setGeoJson(planes)
        s.getSourceAs<GeoJsonSource>("trails")?.setGeoJson(trails)
    }
    LaunchedEffect(style, me) {
        val s = style ?: return@LaunchedEffect
        s.getSourceAs<GeoJsonSource>("me")?.setGeoJson(
            FeatureCollection.fromFeatures(listOfNotNull(me?.let { Feature.fromGeometry(Point.fromLngLat(it.lon, it.lat)) }))
        )
    }
}

private fun isOnline(context: Context): Boolean {
    val cm = context.getSystemService(ConnectivityManager::class.java)
    return cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
}

private fun planes(aircraft: List<Aircraft>, selected: String?) = FeatureCollection.fromFeatures(
    aircraft.filter { it.hasPosition }.map { a ->
        val band = AltitudeScale.band(a)
        Feature.fromGeometry(Point.fromLngLat(a.lon!!, a.lat!!)).apply {
            addStringProperty("hex", a.hex)
            addStringProperty("icon", (if (a.category == "A7") "heli-" else "plane-") + band)
            addNumberProperty("track", a.track ?: 0f)
            addNumberProperty("size", when (a.category) { "A1", "B1", "B4" -> 0.75; "A5" -> 1.2; else -> 1.0 })
            // Fades when the position gets old, so a lost aircraft does not look live
            addNumberProperty("opacity", if (a.positionAge > 15) 0.45 else 1.0)
            addNumberProperty("sel", if (a.hex == selected) 1 else 0)
            addStringProperty("color", AltitudeScale.css(band))
            addStringProperty("label", a.name + (a.altitudeFt?.takeIf { !a.onGround }?.let { "\n" + feet(it) + arrow(a) } ?: ""))
        }
    }
)

private fun arrow(a: Aircraft) = (a.verticalRate ?: 0).let { if (it > 250) " +" else if (it < -250) " -" else "" }

private fun trails(trails: Map<String, List<TrailPoint>>, aircraft: List<Aircraft>, selected: String?): FeatureCollection {
    val out = ArrayList<Feature>()
    val byHex = aircraft.associateBy { it.hex }
    for ((hex, saved) in trails) {
        val a = byHex[hex] ?: continue
        val points = if (a.hasPosition) saved + TrailPoint(a.lat!!, a.lon!!, AltitudeScale.band(a)) else saved
        // One line per stretch at the same altitude, sharing the joining point
        var from = 0
        for (i in 1..points.size) {
            if (i < points.size && points[i].band == points[from].band) continue
            val to = minOf(i, points.size - 1)
            if (to > from) {
                val line = LineString.fromLngLats(points.subList(from, to + 1).map { Point.fromLngLat(it.lon, it.lat) })
                out += Feature.fromGeometry(line).apply {
                    addStringProperty("color", AltitudeScale.css(points[from].band))
                    addNumberProperty("opacity", if (selected == null) 0.55 else if (hex == selected) 1.0 else 0.2)
                }
            }
            from = to
        }
    }
    return FeatureCollection.fromFeatures(out)
}

/** Online style: Italian place names, and a sea that can be told apart from the land. */
private fun localise(s: Style) {
    s.getLayerAs<FillLayer>("water")?.setProperties(fillColor("#10283B"))
    val name = Expression.coalesce(Expression.get("name:it"), Expression.get("name:latin"), Expression.get("name"))
    for (layer in s.layers) if (layer is SymbolLayer && (layer.id.startsWith("place_") || layer.id == "water_name"))
        layer.setProperties(textField(name), textColor("#8794A1"))
}

private fun addLayers(context: Context, s: Style, font: String) {
    val density = context.resources.displayMetrics.density
    for (band in 0..AltitudeScale.UNKNOWN) {
        s.addImage("plane-$band", icon(PLANE, AltitudeScale.argb(band), density))
        s.addImage("heli-$band", icon(HELI, AltitudeScale.argb(band), density))
    }
    for (id in listOf("me", "trails", "planes", "plane-labels")) s.addSource(GeoJsonSource(id))

    s.addLayer(
        CircleLayer("me", "me").withProperties(
            circleRadius(6f), circleColor("#4DA3FF"), circleStrokeColor("#FFFFFF"), circleStrokeWidth(2f)
        )
    )
    s.addLayer(
        LineLayer("trails", "trails").withProperties(
            lineColor(Expression.toColor(Expression.get("color"))),
            lineOpacity(Expression.get("opacity")),
            lineWidth(2.5f), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
        )
    )
    s.addLayer(
        CircleLayer("ring", "planes").withProperties(
            circleRadius(22f), circleColor("rgba(255,255,255,0.10)"), circleStrokeColor("#FFFFFF"), circleStrokeWidth(1.5f)
        ).withFilter(Expression.eq(Expression.get("sel"), Expression.literal(1)))
    )
    s.addLayer(
        SymbolLayer("planes", "planes").withProperties(
            iconImage(Expression.get("icon")),
            iconRotate(Expression.get("track")),
            iconSize(Expression.get("size")),
            iconOpacity(Expression.get("opacity")),
            iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
            iconAllowOverlap(true), iconIgnorePlacement(true),
        )
    )
    // Separate source: if the font cannot be downloaded only the labels go missing, not the aircraft
    s.addLayer(
        SymbolLayer("plane-labels", "plane-labels").withProperties(
            textField(Expression.get("label")),
            textFont(arrayOf(font)),
            textSize(11.5f), textColor(Expression.toColor(Expression.get("color"))),
            textHaloColor("#0B1118"), textHaloWidth(1.6f),
            textAnchor(Property.TEXT_ANCHOR_LEFT), textJustify(Property.TEXT_JUSTIFY_LEFT),
            textOffset(arrayOf(1.6f, 0f)),
            // Without overlap the labels would flicker in and out at every update
            textAllowOverlap(true), textIgnorePlacement(true),
            symbolSortKey(Expression.product(Expression.literal(-1), Expression.get("sel"))),
        )
    )
}

// 64x64, nose up
private const val PLANE =
    "M32,3 C34.6,3 36,7 36,12 L36,24 L60,39 L60,44 L36,36.5 L36,50 L43,55.5 L43,59.5 L32,56.5 L21,59.5 L21,55.5 L28,50 L28,36.5 L4,44 L4,39 L28,24 L28,12 C28,7 29.4,3 32,3 Z"
private const val HELI =
    "M32,12 C37,12 40,17 40,24 C40,31 37,35 34,37 L34,52 L39,54 L39,58 L25,58 L25,54 L30,52 L30,37 C27,35 24,31 24,24 C24,17 27,12 32,12 Z M8,4 L11,1 L56,44 L53,47 Z M53,1 L56,4 L11,47 L8,44 Z"

private fun icon(path: String, color: Int, density: Float): Bitmap {
    val px = (32 * density).toInt()
    val bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.scale(px / 64f, px / 64f)
    val shape: Path = PathParser.createPathFromPathData(path)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.style = Paint.Style.STROKE
    paint.strokeJoin = Paint.Join.ROUND
    paint.strokeWidth = 5f
    paint.color = 0xFF0B1118.toInt()
    canvas.drawPath(shape, paint)
    paint.style = Paint.Style.FILL
    paint.color = color
    canvas.drawPath(shape, paint)
    return bitmap
}
