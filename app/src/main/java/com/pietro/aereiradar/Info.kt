package com.pietro.aereiradar

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

private const val PRIVACY = "https://pietromezzaroba.github.io/aerei-radar/privacy.html"
private const val SOURCE = "https://github.com/PietroMezzaroba/aerei-radar"

private class Part(val name: String, val licence: String, val file: String)

private val PARTS = listOf(
    Part("Aerei Radar", "GPL 2.0 o successiva", "gpl-2.0.txt"),
    Part("dump1090-fa", "GPL 2.0 o successiva", "dump1090.txt"),
    Part("rtl-sdr-blog", "GPL 2.0 o successiva", "gpl-2.0.txt"),
    Part("libusb", "LGPL 2.1 o successiva", "lgpl-2.1.txt"),
    Part("MapLibre Native", "BSD a 2 clausole", "maplibre.txt"),
    Part("AndroidX, Kotlin, OkHttp", "Apache 2.0", "apache-2.0.txt"),
    Part("Google Sans Flex, Noto Sans", "SIL Open Font 1.1", "ofl-1.1.txt"),
)

/** Privacy, source code and licences: Google Play wants the first inside the app, the GPL the other two. */
@Composable
fun Info(close: () -> Unit) {
    var open by rememberSaveable { mutableStateOf<Int?>(null) }
    BackHandler(open != null) { open = null }
    val part = open?.let(PARTS::get)
    if (part != null) Licence(part) { open = null } else About(close) { open = it }
}

@Composable
private fun About(close: () -> Unit, read: (Int) -> Unit) = Column(
    Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 16.dp),
) {
    val links = LocalUriHandler.current
    Row(Modifier.padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Aerei Radar ${BuildConfig.VERSION_NAME}", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
        RoundButton(CloseIcon, "Chiudi informazioni", Raised, Color.White, close)
    }
    Text(
        "Gli aerei arrivano solo dalla tua antenna. La posizione del telefono serve a centrare la mappa e a calcolare le distanze, " +
            "e l'app non la manda allo sviluppatore. La mappa online viene da OpenFreeMap, che riceve la zona che stai guardando.",
        Modifier.padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 16.dp), color = Quiet, style = MaterialTheme.typography.bodyMedium,
    )
    Entry("Informativa sulla privacy", "si apre nel browser") { runCatching { links.openUri(PRIVACY) } }   // without a browser it throws
    Entry("Codice sorgente", "su GitHub, licenza GPL") { runCatching { links.openUri(SOURCE) } }
    Text("Licenze", Modifier.padding(start = 10.dp, top = 16.dp, bottom = 10.dp), style = MaterialTheme.typography.titleLarge)
    PARTS.forEachIndexed { i, p -> Entry(p.name, p.licence) { read(i) } }
    Text(
        "Mappa online: OpenFreeMap, © OpenMapTiles, dati © OpenStreetMap. Mappa offline: Natural Earth e GeoNames (CC BY 4.0). " +
            "App senza alcuna garanzia: non usarla per navigare o per la sicurezza del volo.",
        Modifier.padding(start = 10.dp, end = 10.dp, top = 12.dp), color = Quiet, style = MaterialTheme.typography.labelMedium,
    )
}

@Composable
private fun Entry(title: String, detail: String, click: () -> Unit) = Column(
    Modifier.padding(bottom = 4.dp).fillMaxWidth().heightIn(min = 60.dp).clip(RoundedCornerShape(24.dp)).background(Raised)
        .clickable(role = Role.Button, onClick = click).padding(horizontal = 20.dp, vertical = 10.dp),
    verticalArrangement = Arrangement.Center,
) {
    Text(title, style = MaterialTheme.typography.titleMedium)
    Text(detail, color = Quiet, style = MaterialTheme.typography.labelMedium)
}

@Composable
private fun Licence(part: Part, back: () -> Unit) = Column(Modifier.padding(top = 18.dp)) {
    val context = LocalContext.current
    val lines = remember(part) { context.assets.open("licenze/${part.file}").bufferedReader().use { it.readLines() } }
    Row(Modifier.padding(start = 16.dp, end = 26.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        RoundButton(BackIcon, "Torna alle informazioni", Raised, Color.White, back)
        Text(part.name, Modifier.padding(start = 14.dp), style = MaterialTheme.typography.titleLarge)
    }
    LazyColumn(contentPadding = PaddingValues(start = 26.dp, end = 26.dp, bottom = 16.dp)) {
        items(lines) { Text(it, color = Quiet, style = MaterialTheme.typography.labelMedium) }
    }
}
