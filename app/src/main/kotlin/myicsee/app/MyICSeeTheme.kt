package myicsee.app

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private const val DAY_BACKGROUND = 0xFFF1F5F8
private const val DAY_ON_BACKGROUND = 0xFF11202F
private const val DAY_ON_PRIMARY_CONTAINER = 0xFF005344
private const val DAY_ON_SECONDARY_CONTAINER = 0xFF123D6C
private const val DAY_ON_SURFACE = 0xFF11202F
private const val DAY_ON_SURFACE_VARIANT = 0xFF506276
private const val DAY_OUTLINE = 0xFF708196
private const val DAY_OUTLINE_VARIANT = 0xFFDAE4ED
private const val DAY_PRIMARY = 0xFF006B5A
private const val DAY_PRIMARY_CONTAINER = 0xFFCEF5E9
private const val DAY_SECONDARY = 0xFF275E99
private const val DAY_SECONDARY_CONTAINER = 0xFFDFEDFF
private const val DAY_SURFACE_CONTAINER = 0xFFF4F8FA
private const val DAY_SURFACE_CONTAINER_HIGHEST = 0xFFE1EAF1
private const val DAY_SURFACE_CONTAINER_LOW = 0xFFF8FBFD
private const val DAY_SURFACE_VARIANT = 0xFFEBF1F6
private const val NIGHT_BACKGROUND = 0xFF0A1019
private const val NIGHT_ERROR = 0xFFFFB4AE
private const val NIGHT_ON_BACKGROUND = 0xFFF0F5FB
private const val NIGHT_ON_PRIMARY = 0xFF042D28
private const val NIGHT_ON_PRIMARY_CONTAINER = 0xFF92F0D8
private const val NIGHT_ON_SECONDARY = 0xFF002F58
private const val NIGHT_ON_SECONDARY_CONTAINER = 0xFFCCE4FF
private const val NIGHT_ON_SURFACE = 0xFFF0F5FB
private const val NIGHT_ON_SURFACE_VARIANT = 0xFFADBDCF
private const val NIGHT_OUTLINE = 0xFF8495A8
private const val NIGHT_OUTLINE_VARIANT = 0xFF2A3849
private const val NIGHT_PRIMARY = 0xFF66E6C6
private const val NIGHT_PRIMARY_CONTAINER = 0xFF143D38
private const val NIGHT_SECONDARY = 0xFF9DC8FF
private const val NIGHT_SECONDARY_CONTAINER = 0xFF203950
private const val NIGHT_SURFACE = 0xFF131D2A
private const val NIGHT_SURFACE_CONTAINER = 0xFF162231
private const val NIGHT_SURFACE_CONTAINER_HIGH = 0xFF1E2B3C
private const val NIGHT_SURFACE_CONTAINER_HIGHEST = 0xFF273749
private const val NIGHT_SURFACE_CONTAINER_LOW = 0xFF111A26
private const val NIGHT_SURFACE_CONTAINER_LOWEST = 0xFF090F17
private const val NIGHT_SURFACE_VARIANT = 0xFF213042

internal val Night =
    darkColorScheme(
        primary = Color(NIGHT_PRIMARY),
        onPrimary = Color(NIGHT_ON_PRIMARY),
        primaryContainer = Color(NIGHT_PRIMARY_CONTAINER),
        onPrimaryContainer = Color(NIGHT_ON_PRIMARY_CONTAINER),
        secondary = Color(NIGHT_SECONDARY),
        onSecondary = Color(NIGHT_ON_SECONDARY),
        secondaryContainer = Color(NIGHT_SECONDARY_CONTAINER),
        onSecondaryContainer = Color(NIGHT_ON_SECONDARY_CONTAINER),
        background = Color(NIGHT_BACKGROUND),
        onBackground = Color(NIGHT_ON_BACKGROUND),
        surface = Color(NIGHT_SURFACE),
        onSurface = Color(NIGHT_ON_SURFACE),
        surfaceVariant = Color(NIGHT_SURFACE_VARIANT),
        onSurfaceVariant = Color(NIGHT_ON_SURFACE_VARIANT),
        surfaceContainerLowest = Color(NIGHT_SURFACE_CONTAINER_LOWEST),
        surfaceContainerLow = Color(NIGHT_SURFACE_CONTAINER_LOW),
        surfaceContainer = Color(NIGHT_SURFACE_CONTAINER),
        surfaceContainerHigh = Color(NIGHT_SURFACE_CONTAINER_HIGH),
        surfaceContainerHighest = Color(NIGHT_SURFACE_CONTAINER_HIGHEST),
        outline = Color(NIGHT_OUTLINE),
        outlineVariant = Color(NIGHT_OUTLINE_VARIANT),
        error = Color(NIGHT_ERROR),
    )
internal val Day =
    lightColorScheme(
        primary = Color(DAY_PRIMARY),
        onPrimary = Color.White,
        primaryContainer = Color(DAY_PRIMARY_CONTAINER),
        onPrimaryContainer = Color(DAY_ON_PRIMARY_CONTAINER),
        secondary = Color(DAY_SECONDARY),
        onSecondary = Color.White,
        secondaryContainer = Color(DAY_SECONDARY_CONTAINER),
        onSecondaryContainer = Color(DAY_ON_SECONDARY_CONTAINER),
        background = Color(DAY_BACKGROUND),
        onBackground = Color(DAY_ON_BACKGROUND),
        surface = Color.White,
        onSurface = Color(DAY_ON_SURFACE),
        surfaceVariant = Color(DAY_SURFACE_VARIANT),
        onSurfaceVariant = Color(DAY_ON_SURFACE_VARIANT),
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = Color(DAY_SURFACE_CONTAINER_LOW),
        surfaceContainer = Color(DAY_SURFACE_CONTAINER),
        surfaceContainerHigh = Color.White,
        surfaceContainerHighest = Color(DAY_SURFACE_CONTAINER_HIGHEST),
        outline = Color(DAY_OUTLINE),
        outlineVariant = Color(DAY_OUTLINE_VARIANT),
    )
private val type =
    Typography(
        headlineLarge =
            TextStyle(
                fontWeight = FontWeight.Bold,
                fontSize = 31.sp,
                lineHeight = 38.sp,
                letterSpacing = (-0.8).sp,
            ),
        headlineSmall =
            TextStyle(
                fontWeight = FontWeight.SemiBold,
                fontSize = 23.sp,
                lineHeight = 30.sp,
                letterSpacing = (-0.4).sp,
            ),
        titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 24.sp),
        labelLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp),
    )

@Composable
internal fun MyICSeeTheme(
    dark: Boolean,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (dark) Night else Day,
        typography = type,
        shapes =
            Shapes(
                small = RoundedCornerShape(12.dp),
                medium = RoundedCornerShape(16.dp),
                large = RoundedCornerShape(22.dp),
                extraLarge = RoundedCornerShape(28.dp),
            ),
        content = content,
    )
}
