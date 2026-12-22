package com.pietro.aereiradar

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private val integers = NumberFormat.getIntegerInstance(Locale.ITALY)
fun number(n: Int): String = integers.format(n)
fun feet(ft: Int): String = number(ft) + " ft"
private fun signed(n: Int) = (if (n > 0) "+" else if (n < 0) "−" else "") + number(abs(n))

private fun colorOf(a: Aircraft) = if (a.emergency != null) Bad else Color(AltitudeScale.argb(AltitudeScale.band(a)))

private enum class Sheet { SETUP, SUMMARY, LIST, DETAILS, INFO }

@Composable
fun RadarScreen(receiver: Receiver, me: Position?, start: Position?) {
    val state by receiver.state.collectAsStateWithLifecycle()
    RadarScreen(state, me, start, receiver::retry)
}

@Composable
fun RadarScreen(state: RadarState, me: Position?, start: Position?, retry: () -> Unit) = RadarTheme {
    val controller = remember { MapController() }
    val haptics = LocalHapticFeedback.current
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var showList by rememberSaveable { mutableStateOf(false) }
    var showInfo by rememberSaveable { mutableStateOf(false) }
    var centred by rememberSaveable { mutableStateOf(start != null) }
    val aircraft = state.aircraft.firstOrNull { it.hex == selected }
    val sheet = when {
        showInfo -> Sheet.INFO
        // The aircraft already heard stay for a minute: the buttons to start again must not wait for them to go
        state.status == Status.ERROR || state.status == Status.NEEDS_PERMISSION -> Sheet.SETUP
        state.status != Status.LISTENING && state.aircraft.isEmpty() -> Sheet.SETUP
        aircraft != null -> Sheet.DETAILS
        showList && state.aircraft.isNotEmpty() -> Sheet.LIST
        else -> Sheet.SUMMARY
    }
    val select = { hex: String? ->
        if (hex != null && hex != selected) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
        selected = hex
        showInfo = false
    }

    LaunchedEffect(me) {
        if (!centred && me != null) {
            centred = true
            controller.flyTo(me.lat, me.lon, 7.5)
        }
    }
    // An aircraft that is gone is no longer selected
    LaunchedEffect(aircraft == null, state.status) {
        if (aircraft == null && state.status == Status.LISTENING) selected = null
    }
    BackHandler(showList && aircraft == null) { showList = false }
    BackHandler(aircraft != null) { selected = null }
    BackHandler(showInfo) { showInfo = false }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        // On a wide screen the sheet stands on the left, so the map stays visible
        val wide = maxWidth > maxHeight && maxWidth > 600.dp
        val tallest = if (wide) maxHeight else maxHeight * 0.62f
        var covered by remember { mutableStateOf(0.dp) }
        val chosen by rememberUpdatedState(aircraft)
        LaunchedEffect(selected, wide) {
            if (selected == null) return@LaunchedEffect
            delay(450)   // the sheet has to reach its size before knowing what it covers
            chosen?.let { if (it.lat != null && it.lon != null) controller.reveal(it.lat, it.lon) }
        }
        val density = LocalDensity.current

        RadarMap(controller, state, me, start, aircraft?.hex, select, if (wide) 0.dp else covered, if (wide) 400.dp else 0.dp)

        Row(
            Modifier.fillMaxWidth().safeDrawingPadding().padding(horizontal = 16.dp, vertical = 8.dp)
                .then(if (wide) Modifier.padding(start = 416.dp) else Modifier),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusPill(state, Modifier.weight(1f, fill = false))
            Row(Modifier.padding(start = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RoundButton(InfoIcon, "Informazioni", Color.Black, Color.White) { showInfo = !showInfo }
                if (me != null) RoundButton(LocateIcon, "La mia posizione", Color.Black, Color.White) { controller.flyTo(me.lat, me.lon, 7.5) }
            }
        }

        BottomSheet(
            sheet, aircraft, tallest, wide,
            Modifier.align(Alignment.BottomStart).onSizeChanged { covered = with(density) { it.height.toDp() } },
        ) { shown, last ->
            when (shown) {
                Sheet.SETUP -> Setup(state, retry)
                Sheet.SUMMARY -> Summary(state) { showList = true }
                Sheet.LIST -> AircraftList(state.aircraft, me, { showList = false }) { select(it.hex) }
                Sheet.INFO -> Info { showInfo = false }
                Sheet.DETAILS -> if (last != null) Details(last, me) { selected = null }
            }
        }
    }
}

/** The surface at the bottom: takes the colour of the aircraft it describes, black otherwise. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun BottomSheet(
    sheet: Sheet, aircraft: Aircraft?, tallest: Dp, wide: Boolean, modifier: Modifier,
    content: @Composable (Sheet, Aircraft?) -> Unit,
) {
    // The aircraft is kept while its sheet fades out, or the text would vanish before the surface
    var last by remember { mutableStateOf(aircraft) }
    if (aircraft != null) last = aircraft
    val motion = MaterialTheme.motionScheme
    val colour by animateColorAsState(
        if (sheet == Sheet.DETAILS && aircraft != null) colorOf(aircraft) else Color.Black, motion.defaultEffectsSpec(), label = "sheet",
    )
    val shape = if (wide) RoundedCornerShape(topEnd = 48.dp, bottomEnd = 48.dp) else RoundedCornerShape(topStart = 48.dp, topEnd = 48.dp)
    AnimatedContent(
        sheet,
        modifier.then(if (wide) Modifier.width(400.dp) else Modifier.fillMaxWidth()).heightIn(max = tallest).clip(shape).background(colour)
            .pointerInput(Unit) {},   // or the touches would reach the map underneath
        transitionSpec = {
            fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec()) using
                SizeTransform(clip = false) { _, _ -> motion.defaultSpatialSpec() }
        },
        contentAlignment = Alignment.TopStart,
        label = "sheet content",
    ) { shown ->
        CompositionLocalProvider(LocalContentColor provides if (shown == Sheet.DETAILS) Night else Color.White) {
            Box(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(if (wide) WindowInsetsSides.Vertical + WindowInsetsSides.Start else WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))) {
                content(shown, last)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun RoundButton(icon: ImageVector, label: String, container: Color, ink: Color, click: () -> Unit) =
    FilledIconButton(
        click, IconButtonDefaults.shapes(), Modifier.size(52.dp),
        colors = IconButtonDefaults.filledIconButtonColors(containerColor = container, contentColor = ink),
    ) { Icon(icon, label, Modifier.size(24.dp)) }

@Composable
private fun StatusPill(state: RadarState, modifier: Modifier) {
    val (color, text) = when (state.status) {
        Status.NO_DONGLE -> Quiet to "Chiavetta non collegata"
        Status.NEEDS_PERMISSION -> Warn to "Serve il permesso USB"
        Status.STARTING -> Warn to "Avvio della chiavetta…"
        Status.ERROR -> Bad to "Chiavetta in errore"
        Status.LISTENING -> when {
            state.lossy -> Warn to "Perdo campioni"
            state.messageRate == 0 -> Warn to "Nessun segnale"
            else -> Good to "In ascolto"
        }
    }
    Row(
        modifier.heightIn(min = 52.dp).clip(CircleShape).background(Color.Black).padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(11.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(10.dp))
        Text(if (state.demo) "Prova, non dal vivo" else text, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium)
        if (state.status == Status.LISTENING) {
            Spacer(Modifier.width(10.dp))
            Text("${state.messageRate} msg/s", color = Quiet, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Setup(state: RadarState, retry: () -> Unit) = Column(Modifier.padding(start = 26.dp, end = 26.dp, top = 28.dp, bottom = 24.dp)) {
    val (title, body) = when (state.status) {
        Status.NEEDS_PERMISSION -> "Dai il permesso alla chiavetta" to
            "Android chiede conferma prima di farmi usare la RTL-SDR. Spunta anche «Apri sempre», così la prossima volta parte da sola."
        Status.STARTING -> "Un momento" to "Sto sintonizzando la chiavetta su 1090 MHz."
        Status.ERROR -> "Non riesco a usare la chiavetta" to
            "${state.error ?: "Errore sconosciuto"}. Staccala, riattaccala e riprova."
        else -> "Collega la RTL-SDR V4" to
            "Attaccala alla porta USB-C con un adattatore OTG e monta l'antenna. Gli aerei compaiono da soli."
    }
    if (state.status == Status.STARTING) {
        LoadingIndicator(Modifier.size(64.dp), color = Warn)
        Spacer(Modifier.height(12.dp))
    }
    Text(title, style = MaterialTheme.typography.headlineMedium)
    Spacer(Modifier.height(8.dp))
    Text(body, color = Quiet, style = MaterialTheme.typography.bodyMedium)
    if (state.status == Status.ERROR || state.status == Status.NEEDS_PERMISSION) {
        Spacer(Modifier.height(20.dp))
        Button(
            retry, ButtonDefaults.shapes(), Modifier.height(56.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Warn, contentColor = Night),
        ) { Text(if (state.status == Status.ERROR) "Riprova" else "Chiedi il permesso", style = MaterialTheme.typography.labelLarge) }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Summary(state: RadarState, openList: () -> Unit) = Column(Modifier.padding(start = 26.dp, end = 20.dp, top = 18.dp, bottom = 18.dp)) {
    val placed = state.aircraft.count { it.hasPosition }
    if (state.aircraft.isEmpty()) {
        Spacer(Modifier.height(10.dp))
        Text("Nessun aereo, per ora", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(8.dp))
        Text("Metti l'antenna in verticale, vicino a una finestra o all'aperto", color = Quiet, style = MaterialTheme.typography.bodyMedium)
    } else Row(verticalAlignment = Alignment.CenterVertically) {
        val count by animateIntAsState(state.aircraft.size, label = "count")
        Text("$count", style = MaterialTheme.typography.displayLarge.copy(fontSize = 76.sp, lineHeight = 80.sp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(if (state.aircraft.size == 1) "aereo" else "aerei", style = MaterialTheme.typography.titleLarge)
            Text(
                if (state.status != Status.LISTENING) "ultimi ricevuti, ora non ascolto"
                else "$placed sulla mappa" + if (state.gain > 0) ", guadagno ${String.format(Locale.ITALY, "%.1f", state.gain)} dB" else "",
                color = Quiet, style = MaterialTheme.typography.labelMedium,
            )
        }
        Spacer(Modifier.width(8.dp))
        Button(openList, ButtonDefaults.shapes(), Modifier.height(52.dp)) { Text("Elenco", style = MaterialTheme.typography.labelLarge) }
    }
    Spacer(Modifier.height(16.dp))
    AltitudeLegend(state.aircraft)
}

/** The colour scale, with one mark for each aircraft at its altitude. */
@Composable
private fun AltitudeLegend(aircraft: List<Aircraft>) {
    Canvas(Modifier.fillMaxWidth().height(24.dp).semantics { contentDescription = "Colori delle quote, da terra a 40.000 piedi" }) {
        val bar = 14.dp.toPx()
        val top = (size.height - bar) / 2
        val round = CornerRadius(bar / 2)
        drawRoundRect(Brush.horizontalGradient(AltitudeScale.COLORS.map { Color(it) }), Offset(0f, top), Size(size.width, bar), round)
        val w = 6.dp.toPx()
        val gap = 2.5.dp.toPx()
        for (a in aircraft) {
            val ft = if (a.onGround) 0 else a.altitudeFt ?: continue
            val x = (ft.toFloat() / AltitudeScale.TOP_FT).coerceIn(0f, 1f) * (size.width - w)
            drawRoundRect(Color.Black, Offset(x - gap, 0f), Size(w + 2 * gap, size.height), CornerRadius(w))
            drawRoundRect(Color.White, Offset(x, 0f), Size(w, size.height), CornerRadius(w / 2))
        }
    }
    Spacer(Modifier.height(4.dp))
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        for (t in listOf("0", "10.000", "20.000", "30.000", "40.000 ft")) Text(t, color = Quiet, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun Details(a: Aircraft, me: Position?, close: () -> Unit) = Column(
    Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 16.dp),
) {
    Row(Modifier.padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(a.name, Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        RoundButton(CloseIcon, "Chiudi", Night.copy(alpha = 0.13f), Night, close)
    }
    a.emergency?.let {
        Text(
            it, Modifier.padding(start = 10.dp, top = 4.dp).clip(CircleShape).background(Night).padding(horizontal = 16.dp, vertical = 8.dp),
            color = Color.White, style = MaterialTheme.typography.titleMedium,
        )
    }
    val altitude = a.altitudeFt
    if (a.onGround || altitude == null) {
        Text(if (a.onGround) "A terra" else "Quota ignota", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.displayLarge, maxLines = 1, autoSize = fit(112))
    } else {
        // Counts up and down with the aircraft instead of jumping once a second
        val shown by animateIntAsState(altitude, label = "altitude")
        Text(number(shown), Modifier.padding(start = 6.dp), style = MaterialTheme.typography.displayLarge, maxLines = 1, autoSize = fit(112))
        Text(
            "piedi, ${number((altitude * 0.3048).roundToInt())} m",
            Modifier.padding(start = 10.dp), style = MaterialTheme.typography.bodyLarge,
        )
    }
    Spacer(Modifier.height(18.dp))
    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val tile = Modifier.weight(1f).fillMaxHeight()
        Tile(a.speedKt?.let { number((it * 1.852).roundToInt()) }, "km/h", a.speedKt?.let { "$it kt" }, tile)
        Tile(a.verticalRate?.let(::signed), "ft/min", a.verticalRate?.let { if (it > 250) "in salita" else if (it < -250) "in discesa" else "livellato" }, tile)
        val d = a.distanceKm(me)
        val track = a.track?.let { "${it.roundToInt()}°" }
        if (d != null) Tile("${d.roundToInt()}", "km da te", track?.let { "rotta $it" }, tile) else Tile(track, "rotta", null, tile)
    }
    Text(
        "ICAO ${a.hex}" + (a.squawk?.let { ", squawk $it" } ?: "") + ", visto ${a.seen.roundToInt()} s fa",
        Modifier.padding(start = 10.dp, top = 12.dp), style = MaterialTheme.typography.labelMedium,
    )
    if (!a.hasPosition) Text(
        "Non trasmette la posizione, quindi non può comparire sulla mappa.",
        Modifier.padding(start = 10.dp, top = 6.dp), style = MaterialTheme.typography.labelMedium,
    )
}

private fun fit(max: Int) = TextAutoSize.StepBased(minFontSize = 18.sp, maxFontSize = max.sp, stepSize = 1.sp)

@Composable
private fun Tile(value: String?, unit: String, extra: String?, modifier: Modifier) =
    Column(modifier.clip(RoundedCornerShape(30.dp)).background(Night).padding(horizontal = 14.dp, vertical = 16.dp)) {
        Text(value ?: "—", color = if (value == null) Quiet else Color.White, style = MaterialTheme.typography.headlineMedium, maxLines = 1, autoSize = fit(28))
        Spacer(Modifier.height(2.dp))
        Text(if (value == null) "$unit, non trasmessa" else unit, color = Quiet, style = MaterialTheme.typography.labelMedium)
        if (extra != null) Text(extra, color = Quiet, style = MaterialTheme.typography.labelMedium)
    }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AircraftList(aircraft: List<Aircraft>, me: Position?, close: () -> Unit, pick: (Aircraft) -> Unit) = Column(Modifier.padding(top = 18.dp)) {
    var byDistance by rememberSaveable { mutableStateOf(false) }
    val nearest = byDistance && me != null
    val sorted = if (nearest) aircraft.sortedWith(compareBy<Aircraft> { it.distanceKm(me) ?: Double.MAX_VALUE }.thenBy { it.name })
        else aircraft.sortedWith(compareByDescending<Aircraft> { if (it.onGround) -1 else it.altitudeFt ?: -2 }.thenBy { it.name })
    Row(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (me == null) Text("In ordine di quota", Modifier.weight(1f).padding(start = 10.dp), style = MaterialTheme.typography.headlineMedium)
        else {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
                val colors = ToggleButtonDefaults.colors(containerColor = Raised, contentColor = Color.White, checkedContainerColor = Color.White, checkedContentColor = Night)
                ToggleButton(!byDistance, { byDistance = false }, Modifier.height(52.dp), shapes = ButtonGroupDefaults.connectedLeadingButtonShapes(), colors = colors) {
                    Text("Più alti", style = MaterialTheme.typography.labelLarge)
                }
                ToggleButton(byDistance, { byDistance = true }, Modifier.height(52.dp), shapes = ButtonGroupDefaults.connectedTrailingButtonShapes(), colors = colors) {
                    Text("Più vicini", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        RoundButton(CloseIcon, "Chiudi elenco", Raised, Color.White, close)
    }
    // The list follows the aircraft on screen when the order changes: at the top it must stay at the top
    val list = rememberLazyListState()
    LaunchedEffect(nearest) { list.scrollToItem(0) }
    Snapshot.withoutReadObservation {
        if (list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0) list.requestScrollToItem(0)
    }
    LazyColumn(state = list, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items(sorted, key = { it.hex }) { a -> AircraftRow(a, me, Modifier.animateItem()) { pick(a) } }
    }
}

/** A bar as long as the aircraft is high, so the list reads as a chart. */
@Composable
private fun AircraftRow(a: Aircraft, me: Position?, modifier: Modifier, pick: () -> Unit) {
    val height = if (a.onGround) 0f else (a.altitudeFt ?: 0).toFloat() / AltitudeScale.TOP_FT
    val length by animateFloatAsState(0.62f + 0.38f * height.coerceIn(0f, 1f), label = "length")
    val color = colorOf(a)
    Row(
        modifier.fillMaxWidth(length).heightIn(min = 56.dp).clip(CircleShape).background(color)
            .graphicsLayer { alpha = if (a.positionAge > 15) 0.75f else 1f }
            .clickable(onClick = pick).padding(horizontal = 20.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(a.name, color = Night, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                a.emergency ?: if (!a.hasPosition) "senza posizione" else a.distanceKm(me)?.let { "a ${it.roundToInt()} km" } ?: "ICAO ${a.hex}",
                color = Night, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(if (a.onGround) "A terra" else a.altitudeFt?.let(::feet) ?: "quota ignota", color = Night, style = MaterialTheme.typography.titleMedium, maxLines = 1)
            a.speedKt?.let { Text("$it kt", color = Night, style = MaterialTheme.typography.labelMedium, maxLines = 1) }
        }
    }
}
