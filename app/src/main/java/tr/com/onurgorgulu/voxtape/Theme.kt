@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
package tr.com.onurgorgulu.voxtape

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private fun sora(w: Int) = Font(R.font.sora, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
val Sora = FontFamily(sora(300), sora(400), sora(500), sora(600))

data class Skin(
    val dark: Boolean, val bg: Color, val sheetTop: Color, val sheet: Color, val panel: Color, val line: Color, val edge: Color, val shade: Color,
    val text: Color, val muted: Color, val accent: Color, val on: Color, val onText: Color, val ramp: List<Color>,
) {
    val red = Color(0xFFF0313A)
    private val warm get() = accent == Color(0xFFFF8A6E)
    /** Zemin yukarıda biraz aydınlık, aşağıda [bg]. */
    val back: Brush get() = Brush.verticalGradient(0f to (if (!dark) Color.White else if (warm) Color(0xFF1C1214) else Color(0xFF0B1530)), .6f to bg)
    /** Oynatma ve paylaşma düğmelerinin rengi. */
    val play: Brush get() = Brush.linearGradient(if (warm) listOf(Color(0xFFFF7A5C), Color(0xFFDB2F2B), Color(0xFF9A1020)) else listOf(Color(0xFF5BA4FF), Color(0xFF1E5CF3), Color(0xFF0D33B8)))
}

val Gece = Skin(
    true, Color(0xFF060B18), Color(0xFF121C34), Color(0xFF0A1122), Color(0xFF16213B), Color(0xFF26314C), Color(0x52BED7FF), Color(0xFF00040F),
    Color(0xFFF4F8FF), Color(0xFFA3B2CC), Color(0xFF7CCBFF), Color(0xFFF4F8FF), Color(0xFF071022), listOf(Color(0xFF1454FF), Color(0xFF38B6FF), Color(0xFFE8FBFF))
)
val Inci = Skin(
    false, Color(0xFFF2F4F8), Color.White, Color.White, Color.White, Color(0xFFDFE4EE), Color.White, Color(0xFF8E9AB8),
    Color(0xFF0D1733), Color(0xFF58627B), Color(0xFF2A43D0), Color(0xFF0D1733), Color.White, listOf(Color(0xFF0B1B4D), Color(0xFF2D4BE0), Color(0xFFE5283A))
)
val Kirmizi = Skin(
    true, Color(0xFF0C0A0C), Color(0xFF221A1C), Color(0xFF141012), Color(0xFF241C1E), Color(0xFF382D2F), Color(0x47FFE1D7), Color.Black,
    Color(0xFFFFF6F2), Color(0xFFBCADAC), Color(0xFFFF8A6E), Color(0xFFFFF6F2), Color(0xFF180A08), listOf(Color(0xFFC40A2C), Color(0xFFFF4B2B), Color(0xFFFFE9D6))
)
val LocalSkin = staticCompositionLocalOf { Gece }

@Composable
fun AppTheme(theme: String, content: @Composable () -> Unit) {
    val d = when (theme) { "acik" -> Inci; "kirmizi" -> Kirmizi; "sistem" -> if (isSystemInDarkTheme()) Gece else Inci; else -> Gece }
    val base = if (d.dark) darkColorScheme() else lightColorScheme()
    val cs = base.copy(
        primary = d.accent, onPrimary = d.onText.takeIf { d.dark } ?: Color.White, background = d.bg, onBackground = d.text, surface = d.panel, onSurface = d.text,
        onSurfaceVariant = d.muted, surfaceContainer = d.panel, surfaceContainerHigh = d.panel, surfaceContainerLow = d.panel, surfaceContainerHighest = d.line,
        outline = d.muted, outlineVariant = d.line, error = if (d.dark) Color(0xFFFF7A78) else Color(0xFFC4162A),
        inverseSurface = d.on, inverseOnSurface = d.onText, inversePrimary = if (d.dark) Color(0xFF1D4FC4) else Color(0xFF9DB4FF),
    )
    fun s(size: Int, line: Int, w: Int = 400) = TextStyle(fontFamily = Sora, fontSize = size.sp, lineHeight = line.sp, fontWeight = FontWeight(w))
    val type = Typography(
        headlineSmall = s(23, 30, 600), titleLarge = s(20, 27, 600), titleMedium = s(16, 22, 600), titleSmall = s(15, 20, 500), bodyLarge = s(16, 23), bodyMedium = s(15, 22),
        bodySmall = s(14, 19), labelLarge = s(15, 20, 600), labelMedium = s(14, 18, 500), labelSmall = s(13, 17, 500),
    )
    CompositionLocalProvider(LocalSkin provides d) { MaterialTheme(cs, typography = type, content = content) }
}
