package tr.com.onurgorgulu.voxtape

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val Barlow = FontFamily(
    Font(R.font.barlow_regular, FontWeight.Normal), Font(R.font.barlow_medium, FontWeight.Medium), Font(R.font.barlow_semibold, FontWeight.SemiBold)
)
val Condensed = FontFamily(Font(R.font.barlow_condensed_medium, FontWeight.Medium), Font(R.font.barlow_condensed_semibold, FontWeight.SemiBold))

/** Cihaz yüzeyi renkleri: grafit gövde ya da alüminyum gövde. */
data class Deck(
    val dark: Boolean, val top: Color, val bottom: Color, val panel: Color, val well: Color, val edge: Color,
    val shade: Color, val text: Color, val muted: Color, val red: Color, val amber: Color, val wave: Color,
)

val Graphite = Deck(
    true, Color(0xFF1D2123), Color(0xFF0E1011), Color(0xFF24292B), Color(0xFF0B0D0E), Color(0xFF3B4245),
    Color(0xFF000000), Color(0xFFF2EDE2), Color(0xFFA5AAA7), Color(0xFFEE4B33), Color(0xFFFFB84D), Color(0xFFFFC46B),
)
val Aluminium = Deck(
    false, Color(0xFFE6E8E7), Color(0xFFCDD1D0), Color(0xFFF3F4F3), Color(0xFFD5D9D8), Color(0xFFFFFFFF),
    Color(0xFF7E8685), Color(0xFF191C1D), Color(0xFF505657), Color(0xFFC5301A), Color(0xFF8A5300), Color(0xFF9A4A12),
)
val LocalDeck = staticCompositionLocalOf { Graphite }

@Composable
fun AppTheme(theme: String, content: @Composable () -> Unit) {
    val dark = theme == "koyu" || (theme == "sistem" && isSystemInDarkTheme())
    val d = if (dark) Graphite else Aluminium
    val cs = if (dark) darkColorScheme(
        primary = d.amber, onPrimary = Color(0xFF231500), background = d.bottom, surface = d.panel, onSurface = d.text, onBackground = d.text,
        onSurfaceVariant = d.muted, surfaceContainer = d.panel, surfaceContainerHigh = d.panel, surfaceContainerLow = d.panel, surfaceContainerHighest = Color(0xFF30363A),
        outline = Color(0xFF6E7674), outlineVariant = d.edge, error = d.red, secondaryContainer = Color(0xFF3A3F41), onSecondaryContainer = d.text,
        inverseSurface = d.text, inverseOnSurface = Color(0xFF1B1E1F), inversePrimary = Color(0xFF8A5300),
    ) else lightColorScheme(
        primary = d.amber, onPrimary = Color.White, background = d.bottom, surface = d.panel, onSurface = d.text, onBackground = d.text,
        onSurfaceVariant = d.muted, surfaceContainer = d.panel, surfaceContainerHigh = d.panel, surfaceContainerLow = d.panel, surfaceContainerHighest = Color(0xFFDDE0DF),
        outline = Color(0xFF7A8281), outlineVariant = Color(0xFFBCC2C1), error = d.red, secondaryContainer = Color(0xFFDDE0DF), onSecondaryContainer = d.text,
        inverseSurface = Color(0xFF24292B), inverseOnSurface = Color(0xFFF2EDE2), inversePrimary = Color(0xFFFFB84D),
    )
    fun t(size: Int, line: Int, w: FontWeight = FontWeight.Normal) = TextStyle(fontFamily = Barlow, fontSize = size.sp, lineHeight = line.sp, fontWeight = w)
    val type = Typography(
        headlineSmall = t(24, 30, FontWeight.SemiBold), titleLarge = t(22, 28, FontWeight.SemiBold), titleMedium = t(17, 23, FontWeight.Medium),
        titleSmall = t(15, 20, FontWeight.Medium), bodyLarge = t(17, 24), bodyMedium = t(15, 21), bodySmall = t(14, 19),
        labelLarge = t(15, 20, FontWeight.SemiBold), labelMedium = t(14, 18, FontWeight.Medium), labelSmall = t(13, 17, FontWeight.Medium),
    )
    CompositionLocalProvider(LocalDeck provides d) { MaterialTheme(cs, typography = type, content = content) }
}
