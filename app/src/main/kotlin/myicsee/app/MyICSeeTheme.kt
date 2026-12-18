package myicsee.app

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Night = darkColorScheme(
    primary = Color(0xFF66E6C6), onPrimary = Color(0xFF042D28),
    primaryContainer = Color(0xFF143D38), onPrimaryContainer = Color(0xFF92F0D8),
    secondary = Color(0xFF9DC8FF), onSecondary = Color(0xFF002F58),
    secondaryContainer = Color(0xFF203950), onSecondaryContainer = Color(0xFFCCE4FF),
    background = Color(0xFF0A1019), onBackground = Color(0xFFF0F5FB),
    surface = Color(0xFF131D2A), onSurface = Color(0xFFF0F5FB),
    surfaceVariant = Color(0xFF213042), onSurfaceVariant = Color(0xFFADBDCF),
    surfaceContainerLowest = Color(0xFF090F17), surfaceContainerLow = Color(0xFF111A26),
    surfaceContainer = Color(0xFF162231), surfaceContainerHigh = Color(0xFF1E2B3C),
    surfaceContainerHighest = Color(0xFF273749), outline = Color(0xFF8495A8),
    outlineVariant = Color(0xFF2A3849), error = Color(0xFFFFB4AE)
)
private val Day = lightColorScheme(
    primary = Color(0xFF006B5A), onPrimary = Color.White,
    primaryContainer = Color(0xFFCEF5E9), onPrimaryContainer = Color(0xFF005344),
    secondary = Color(0xFF275E99), onSecondary = Color.White,
    secondaryContainer = Color(0xFFDFEDFF), onSecondaryContainer = Color(0xFF123D6C),
    background = Color(0xFFF1F5F8), onBackground = Color(0xFF11202F),
    surface = Color.White, onSurface = Color(0xFF11202F),
    surfaceVariant = Color(0xFFEBF1F6), onSurfaceVariant = Color(0xFF506276),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF8FBFD),
    surfaceContainer = Color(0xFFF4F8FA), surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Color(0xFFE1EAF1), outline = Color(0xFF708196),
    outlineVariant = Color(0xFFDAE4ED)
)
private val type = Typography(
    headlineLarge = TextStyle(fontWeight = FontWeight.Bold, fontSize = 31.sp, lineHeight = 38.sp, letterSpacing = (-0.8).sp),
    headlineSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 23.sp, lineHeight = 30.sp, letterSpacing = (-0.4).sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 24.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp)
)

@Composable
internal fun MyICSeeTheme(dark: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (dark) Night else Day,
        typography = type,
        shapes = Shapes(
            small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(16.dp),
            large = RoundedCornerShape(22.dp), extraLarge = RoundedCornerShape(28.dp)
        ),
        content = content
    )
}
