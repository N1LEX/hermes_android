package io.n1lex.hermes.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import io.n1lex.hermes.R

/** Portal design tokens (apps/desktop/src/app/redesign/tokens, Hermes v1.0.0). */
object Portal {
    val window = Color(0xFF0A0A1A)
    val navy = Color(0xFF0B0B24)
    val blue = Color(0xFF0000F2)
    val blueInkDark = Color(0xFF8585FF)
    val danger = Color(0xFFFF8080)
    fun ink(alpha: Float) = Color.White.copy(alpha = alpha)

    val display = FontFamily(Font(R.font.oswald, FontWeight.Light))
    val sans = FontFamily(Font(R.font.mona_sans))
    val mono = FontFamily.Monospace
}

/** Native screens wear the redesign's navy chrome in both system modes; the Webapp follows its own
 *  light/dark setting. */
@Composable
fun HermesTheme(content: @Composable () -> Unit) {
    val scheme = darkColorScheme(
        primary = Portal.blue, onPrimary = Color.White,
        background = Portal.window, onBackground = Portal.ink(.9f),
        surface = Portal.navy, onSurface = Portal.ink(.9f),
        error = Portal.danger,
    )
    MaterialTheme(colorScheme = scheme, content = content)
}
