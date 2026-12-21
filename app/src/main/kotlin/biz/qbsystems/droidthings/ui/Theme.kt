package biz.qbsystems.droidthings.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val Dark = darkColorScheme(
    primary = Color(0xFFFF7A4D),
    onPrimary = Color(0xFF2B0D02),
    primaryContainer = Color(0xFF4A2213),
    onPrimaryContainer = Color(0xFFFFDBCE),
    secondary = Color(0xFFC9C5C1),
    onSecondary = Color(0xFF1F1D1B),
    secondaryContainer = Color(0xFF34312E),
    onSecondaryContainer = Color(0xFFEDE7E2),
    background = Color(0xFF131416),
    onBackground = Color(0xFFEDEAE7),
    surface = Color(0xFF131416),
    onSurface = Color(0xFFEDEAE7),
    surfaceVariant = Color(0xFF26282C),
    onSurfaceVariant = Color(0xFFA9A6A3),
    surfaceContainerLowest = Color(0xFF0D0E10),
    surfaceContainerLow = Color(0xFF191A1D),
    surfaceContainer = Color(0xFF1D1F22),
    surfaceContainerHigh = Color(0xFF26282C),
    surfaceContainerHighest = Color(0xFF303237),
    outline = Color(0xFF77736F),
    outlineVariant = Color(0xFF3A3C40),
)

private val Light = lightColorScheme(
    primary = Color(0xFFB83F14),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDBCE),
    onPrimaryContainer = Color(0xFF3A0F00),
    secondary = Color(0xFF5E5853),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFEAE2DB),
    onSecondaryContainer = Color(0xFF241F1B),
    background = Color(0xFFF7F5F2),
    onBackground = Color(0xFF1D1C1A),
    surface = Color(0xFFF7F5F2),
    onSurface = Color(0xFF1D1C1A),
    surfaceVariant = Color(0xFFEAE6E1),
    onSurfaceVariant = Color(0xFF625D58),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF1EEEA),
    surfaceContainer = Color(0xFFECE8E3),
    surfaceContainerHigh = Color(0xFFE6E1DC),
    surfaceContainerHighest = Color(0xFFDFDAD4),
    outline = Color(0xFF8A847E),
    outlineVariant = Color(0xFFD3CDC6),
)

@Composable
fun DroidThingsTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (dark) Dark else Light,
        shapes = Shapes(
            small = RoundedCornerShape(10.dp),
            medium = RoundedCornerShape(14.dp),
            large = RoundedCornerShape(20.dp),
        ),
        content = content,
    )
}
