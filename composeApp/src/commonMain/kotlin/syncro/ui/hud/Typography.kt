package syncro.ui.hud

import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

@Composable
fun rememberHudTypography(): Typography {
    val dmMono = rememberDmMonoFamily()
    val figtree = rememberFigtreeFamily()
    return Typography(
        labelLarge = TextStyle(
            fontFamily = figtree,
            fontWeight = FontWeight.Bold,
            fontSize = 16.sp,
            lineHeight = 20.sp,
            letterSpacing = 0.5.sp,
        ),
        labelSmall = TextStyle(
            fontFamily = dmMono,
            fontWeight = FontWeight.Normal,
            fontSize = 13.sp,
            lineHeight = 16.sp,
            letterSpacing = 0.1.sp,
        ),
        // Compact chrome (statistics legend, graph toggle): smaller DM Mono.
        labelMedium = TextStyle(
            fontFamily = dmMono,
            fontWeight = FontWeight.Normal,
            fontSize = 11.sp,
            lineHeight = 14.sp,
            letterSpacing = 0.1.sp,
        ),
    )
}
