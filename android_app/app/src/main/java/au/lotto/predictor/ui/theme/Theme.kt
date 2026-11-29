package au.lotto.predictor.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val DeepNavy = Color(0xFF061017)
val CardSlate = Color(0xFF0E1D28)
val ElevatedSlate = Color(0xFF162A38)
val EmeraldAccent = Color(0xFF10B981)
val GoldAccent = Color(0xFFFBBF24)
val AmberWarm = Color(0xFFF59E0B)
val SkyBlueBall = Color(0xFF38BDF8)
val TextPrimary = Color(0xFFF8FAFC)
val TextSecondary = Color(0xFF9FB3C8)
val BorderSubtle = Color(0xFF213B4D)

private val DarkScheme = darkColorScheme(
    primary = EmeraldAccent,
    onPrimary = Color(0xFF052E16),
    secondary = GoldAccent,
    onSecondary = Color(0xFF1C1917),
    tertiary = SkyBlueBall,
    background = DeepNavy,
    onBackground = TextPrimary,
    surface = CardSlate,
    onSurface = TextPrimary,
    surfaceVariant = ElevatedSlate,
    onSurfaceVariant = TextSecondary,
    outline = BorderSubtle
)

@Composable
fun AULottoTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkScheme,
        content = content
    )
}
