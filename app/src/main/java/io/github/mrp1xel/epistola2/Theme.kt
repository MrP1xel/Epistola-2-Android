package io.github.mrp1xel.epistola2

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

/** Couleurs du papier, les mêmes que sur Linux. */
@Immutable
class Paper(
    val dark: Boolean,
    val bar: Color, val side: Color, val list: Color, val reader: Color, val card: Color, val field: Color,
    val line: Color, val soft: Color, val text: Color, val muted: Color, val wax: Color, val onWax: Color,
    val link: Color, val warn: Color, val onWarn: Color, val safe: Color,
)

private val Light = Paper(
    false, Color(0xFFF7EDD8), Color(0xFFF2E6CC), Color(0xFFFFFDF6), Color(0xFFFEFAF0), Color(0xFFF8EEDC), Color(0xFFEADDC0),
    Color(0xFFDFCDA5), Color(0xFFEADFC6), Color(0xFF3A2C1E), Color(0xFF7A6546), Color(0xFFB3312A), Color(0xFFFFF7E8),
    Color(0xFFB3312A), Color(0xFFFBF0D3), Color(0xFF6E470D), Color(0xFF2F7138),
)
private val Dark = Paper(
    true, Color(0xFF2A2018), Color(0xFF261D16), Color(0xFF211A14), Color(0xFF1C1611), Color(0xFF33291E), Color(0xFF33291E),
    Color(0xFF4D3D2A), Color(0xFF3B2F21), Color(0xFFEFE3CB), Color(0xFFB8A888), Color(0xFFC8402F), Color(0xFFFFF7E8),
    Color(0xFFEF8A76), Color(0xFF4A3516), Color(0xFFF2C879), Color(0xFF8CC98F),
)

val LocalPaper = staticCompositionLocalOf { Light }
val paper: Paper @Composable get() = LocalPaper.current

/** Titres du courrier, en caractères à empattements. */
val Title = TextStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 28.sp)

@Composable
fun isDark(theme: String) = when (theme) {
    "dark" -> true
    "light" -> false
    else -> isSystemInDarkTheme()
}

@Composable
fun EpistolaTheme(dark: Boolean, content: @Composable () -> Unit) {
    val p = if (dark) Dark else Light
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val colors = base.copy(
        primary = if (dark) p.link else p.wax, onPrimary = if (dark) Color(0xFF33110B) else p.onWax,
        primaryContainer = p.wax, onPrimaryContainer = p.onWax,
        secondary = p.muted, onSecondary = p.list, secondaryContainer = p.field, onSecondaryContainer = p.text,
        tertiary = p.safe, background = p.reader, onBackground = p.text, surface = p.list, onSurface = p.text,
        surfaceVariant = p.card, onSurfaceVariant = p.muted, surfaceTint = Color.Transparent,
        surfaceContainerLowest = p.list, surfaceContainerLow = p.list, surfaceContainer = p.card, surfaceContainerHigh = p.card, surfaceContainerHighest = p.field,
        outline = p.muted, outlineVariant = p.line, inverseSurface = if (dark) Color(0xFFEFE3CB) else Color(0xFF3A2C1E),
        inverseOnSurface = if (dark) Color(0xFF2A2018) else Color(0xFFFFF7E8), inversePrimary = if (dark) Color(0xFFB3312A) else Color(0xFFF2B6A8),
        error = p.link, onError = p.onWax,
    )
    val type = Typography().let {
        it.copy(titleLarge = Title, headlineSmall = Title.copy(fontSize = 21.sp), titleMedium = it.titleMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp), bodyMedium = it.bodyMedium.copy(letterSpacing = 0.sp), bodySmall = it.bodySmall.copy(letterSpacing = 0.sp), bodyLarge = it.bodyLarge.copy(letterSpacing = 0.sp))
    }
    CompositionLocalProvider(LocalPaper provides p) {
        MaterialTheme(colors, Shapes(extraSmall = RoundedCornerShape(10.dp), small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(14.dp)), type) {
            CompositionLocalProvider(LocalContentColor provides p.text, content = content)
        }
    }
}
