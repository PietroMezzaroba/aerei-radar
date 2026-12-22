package com.pietro.aereiradar

import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/**
 * "Il colore è il dato": black and greys everywhere, and the only colours are the ones of [AltitudeScale].
 * Text on a coloured surface is always [Night]: every colour of the scale is light enough for it.
 */
val Night = Color(0xFF0B0B0E)
val Raised = Color(0xFF24242A)
val Quiet = Color(0xFFB9B9C2)
val Good = Color(0xFF26DEB2)
val Warn = Color(0xFFFFC41C)
val Bad = Color(0xFFFF5A5F)

@OptIn(ExperimentalTextApi::class)
private fun flex(weight: Int, width: Float = 100f, optical: Float = 18f) = Font(
    R.font.google_sans_flex, FontWeight(weight),
    variationSettings = FontVariation.Settings(
        FontVariation.weight(weight), FontVariation.width(width), FontVariation.Setting("opsz", optical),
    ),
)

private val Text = FontFamily(flex(500), flex(600), flex(700), flex(800))
private val Figures = FontFamily(flex(800, 78f, 144f))
private const val TABULAR = "tnum"

private fun text(size: Int, weight: Int, line: Int = size * 5 / 4) =
    TextStyle(fontFamily = Text, fontWeight = FontWeight(weight), fontSize = size.sp, lineHeight = line.sp, fontFeatureSettings = TABULAR)

private val Type = Typography(
    displayLarge = TextStyle(
        fontFamily = Figures, fontWeight = FontWeight(800), fontSize = 112.sp, lineHeight = 112.sp,
        letterSpacing = (-0.033).em, fontFeatureSettings = TABULAR,
    ),
    headlineMedium = text(28, 800),
    titleLarge = text(26, 800),
    titleMedium = text(17, 700),
    bodyLarge = text(17, 600, 23),
    bodyMedium = text(16, 500, 23),
    labelLarge = text(16, 700),
    labelMedium = text(14, 500, 18),
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun RadarTheme(content: @Composable () -> Unit) = MaterialExpressiveTheme(
    colorScheme = darkColorScheme(
        primary = Color.White, onPrimary = Night,
        background = Color.Black, onBackground = Color.White,
        surface = Color.Black, onSurface = Color.White, onSurfaceVariant = Quiet,
        surfaceContainer = Raised, surfaceContainerHigh = Raised, secondaryContainer = Raised, onSecondaryContainer = Color.White,
        error = Bad, onError = Night,
    ),
    motionScheme = MotionScheme.expressive(),
    typography = Type,
) {
    CompositionLocalProvider(LocalContentColor provides Color.White, content = content)
}

private fun stroked(name: String, path: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
    addPathNodes(path), stroke = SolidColor(Color.White), strokeLineWidth = 2.2f,
    strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
).build()

val CloseIcon = stroked("close", "M6 6L18 18M18 6L6 18")
val LocateIcon = stroked("locate", "M12 5.5A6.5 6.5 0 1 1 12 18.500A6.5 6.5 0 1 1 12 5.5ZM12 2V5.5M12 18.500V22M2 12H5.5M18.500 12H22")
val InfoIcon = stroked("info", "M12 3A9 9 0 1 1 12 21A9 9 0 1 1 12 3ZM12 11V16.500M12 7.500V7.600")
val BackIcon = stroked("back", "M19 12H5M11 6L5 12L11 18")
