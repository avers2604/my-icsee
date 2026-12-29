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

private const val DAY_BACKGROUND = 0xFFF1F5F7
private const val DAY_ON_BACKGROUND = 0xFF0F2337
private const val DAY_ON_PRIMARY_CONTAINER = 0xFF005344
private const val DAY_ON_SECONDARY_CONTAINER = 0xFF123D6C
private const val DAY_ON_SURFACE = 0xFF0F2337
private const val DAY_ON_SURFACE_VARIANT = 0xFF506276
private const val DAY_OUTLINE = 0xFF708196
private const val DAY_OUTLINE_VARIANT = 0xFFD7E3EB
private const val DAY_PRIMARY = 0xFF00695D
private const val DAY_PRIMARY_CONTAINER = 0xFFC5F5EC
private const val DAY_SECONDARY = 0xFF275E99
private const val DAY_SECONDARY_CONTAINER = 0xFFDFEDFF
private const val DAY_SURFACE_CONTAINER = 0xFFF4F8FA
private const val DAY_SURFACE_CONTAINER_HIGHEST = 0xFFE1EAF1
private const val DAY_SURFACE_CONTAINER_LOW = 0xFFF8FBFD
private const val DAY_SURFACE_VARIANT = 0xFFE0E8EF
private const val NIGHT_BACKGROUND = 0xFF0A111C
private const val NIGHT_ERROR = 0xFFFFB4AE
private const val NIGHT_ON_BACKGROUND = 0xFFF2F7FC
private const val NIGHT_ON_PRIMARY = 0xFF05302F
private const val NIGHT_ON_PRIMARY_CONTAINER = 0xFF7EEFE0
private const val NIGHT_ON_SECONDARY = 0xFF002F58
private const val NIGHT_ON_SECONDARY_CONTAINER = 0xFFCCE4FF
private const val NIGHT_ON_SURFACE = 0xFFF2F7FC
private const val NIGHT_ON_SURFACE_VARIANT = 0xFFA3B7CB
private const val NIGHT_OUTLINE = 0xFF8495A8
private const val NIGHT_OUTLINE_VARIANT = 0xFF26394C
private const val NIGHT_PRIMARY = 0xFF64E6CB
private const val NIGHT_PRIMARY_CONTAINER = 0xFF123834
private const val NIGHT_SECONDARY = 0xFF92C5FF
private const val NIGHT_SECONDARY_CONTAINER = 0xFF1A3855
private const val NIGHT_SURFACE = 0xFF141F2E
private const val NIGHT_SURFACE_CONTAINER = 0xFF162334
private const val NIGHT_SURFACE_CONTAINER_HIGH = 0xFF1A2C40
private const val NIGHT_SURFACE_CONTAINER_HIGHEST = 0xFF273749
private const val NIGHT_SURFACE_CONTAINER_LOW = 0xFF101C29
private const val NIGHT_SURFACE_CONTAINER_LOWEST = 0xFF090F17
private const val NIGHT_SURFACE_VARIANT = 0xFF203043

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
                fontSize = 26.sp,
                lineHeight = 34.sp,
                letterSpacing = (-0.8).sp,
            ),
        headlineSmall =
            TextStyle(
                fontWeight = FontWeight.SemiBold,
                fontSize = 22.sp,
                lineHeight = 30.sp,
                letterSpacing = (-0.4).sp,
            ),
        titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 24.sp),
        labelLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
        labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
        bodyMedium = TextStyle(fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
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
                small = RoundedCornerShape(10.dp),
                medium = RoundedCornerShape(14.dp),
                large = RoundedCornerShape(18.dp),
                extraLarge = RoundedCornerShape(22.dp),
            ),
        content = content,
    )
}
