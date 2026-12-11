package io.n1lex.hermes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val TERMINAL_KEYS = listOf(
    "Esc" to "Escape", "Tab" to "Tab", "Ctrl" to "Ctrl", "Alt" to "Alt",
    "←" to "ArrowLeft", "↑" to "ArrowUp", "↓" to "ArrowDown", "→" to "ArrowRight",
    "Home" to "Home", "End" to "End", "PgUp" to "PageUp", "PgDn" to "PageDown",
)

/** Extra keys row shown above the soft keyboard while a terminal has focus (Termux-style). */
@Composable
fun TerminalKeyRow(ctrl: Boolean, alt: Boolean, onKey: (String) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(Portal.navy)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        TERMINAL_KEYS.forEach { (label, key) ->
            val active = (key == "Ctrl" && ctrl) || (key == "Alt" && alt)
            Box(
                Modifier
                    .height(40.dp)
                    .widthIn(min = 44.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (active) Portal.blue else Portal.ink(.07f))
                    .clickable { onKey(key) }
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, fontFamily = Portal.mono, fontSize = 14.sp, color = Portal.ink(if (active) 1f else .85f))
            }
        }
    }
}
