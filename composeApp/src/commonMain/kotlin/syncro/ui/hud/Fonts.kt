package syncro.ui.hud

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import org.jetbrains.compose.resources.Font
import syncro.composeapp.generated.resources.Res
import syncro.composeapp.generated.resources.dm_mono_regular
import syncro.composeapp.generated.resources.figtree_bold

@Composable
fun rememberDmMonoFamily(): FontFamily {
    val font = Font(Res.font.dm_mono_regular, weight = FontWeight.Normal)
    return remember(font) { FontFamily(font) }
}

@Composable
fun rememberFigtreeFamily(): FontFamily {
    val font = Font(Res.font.figtree_bold, weight = FontWeight.Bold)
    return remember(font) { FontFamily(font) }
}
