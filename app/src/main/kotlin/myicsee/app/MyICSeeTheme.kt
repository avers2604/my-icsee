package myicsee.app

import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Night = darkColorScheme(
    primary=Color(0xFF9DCBFF),onPrimary=Color(0xFF00315C),
    primaryContainer=Color(0xFF174B78),onPrimaryContainer=Color(0xFFD4E5FF),
    secondary=Color(0xFF8FD4BF),onSecondary=Color(0xFF00382D),
    secondaryContainer=Color(0xFF1A5144),onSecondaryContainer=Color(0xFFB5F1DE),
    background=Color(0xFF101720),onBackground=Color(0xFFE2E9F2),
    surface=Color(0xFF101720),onSurface=Color(0xFFE2E9F2),
    surfaceVariant=Color(0xFF273441),onSurfaceVariant=Color(0xFFBCC9D6),
    outline=Color(0xFF8995A3),surfaceContainer=Color(0xFF1A2530)
)
private val Day = lightColorScheme(
    primary=Color(0xFF205D99),onPrimary=Color.White,
    primaryContainer=Color(0xFFD4E5FF),onPrimaryContainer=Color(0xFF08315A),
    secondary=Color(0xFF146858),onSecondary=Color.White,
    secondaryContainer=Color(0xFFB5F1DE),onSecondaryContainer=Color(0xFF00382D),
    background=Color(0xFFF6F8FC),onBackground=Color(0xFF182330),
    surface=Color(0xFFF6F8FC),onSurface=Color(0xFF182330),
    surfaceVariant=Color(0xFFDFE6EF),onSurfaceVariant=Color(0xFF414D5B),
    outline=Color(0xFF717D8B),surfaceContainer=Color(0xFFE9EFF7)
)
@Composable internal fun MyICSeeTheme(dark:Boolean,content:@Composable ()->Unit){
    MaterialTheme(colorScheme=if(dark)Night else Day,content=content)
}
