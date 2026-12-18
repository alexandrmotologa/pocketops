package space.mtlglabs.pocketops.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object PocketOpsColors {
    val SlateIndigo = Color(0xFF312E81)
    val SlateIndigoLight = Color(0xFF4338CA)
    val IndigoContainerLight = Color(0xFFE0E7FF)
    val IndigoSoftDark = Color(0xFFA5B4FC)
    val IndigoContainerDark = Color(0xFF1E1B4B)

    val ActionMint = Color(0xFF059669)
    val ActionMintContainerLight = Color(0xFFD1FAE5)
    val ActionMintDark = Color(0xFF34D399)
    val ActionMintContainerDark = Color(0xFF064E3B)

    val CriticalCoral = Color(0xFFE11D48)
    val CriticalCoralContainerLight = Color(0xFFFFE4E6)
    val CriticalCoralDark = Color(0xFFFB7185)
    val CriticalCoralContainerDark = Color(0xFF4C0519)

    val AmberWarning = Color(0xFFD97706)
    val AmberContainerLight = Color(0xFFFEF3C7)
    val AmberWarningDark = Color(0xFFFBBF24)
    val AmberContainerDark = Color(0xFF451A03)

    val WarmSand = Color(0xFFF8F7F4)
    val WarmSandContainer = Color(0xFFEFEDE7)
    val HairlineLight = Color(0xFFE2DFD7)

    val DarkCanvas = Color(0xFF111318)
    val DarkSurface = Color(0xFF191C24)
    val DarkSurfaceVariant = Color(0xFF222733)
    val HairlineDark = Color(0xFF2C3240)
}

private val LightColorScheme = lightColorScheme(
    primary = PocketOpsColors.SlateIndigo,
    onPrimary = Color.White,
    primaryContainer = PocketOpsColors.IndigoContainerLight,
    onPrimaryContainer = PocketOpsColors.SlateIndigo,
    secondary = PocketOpsColors.ActionMint,
    onSecondary = Color.White,
    secondaryContainer = PocketOpsColors.ActionMintContainerLight,
    onSecondaryContainer = Color(0xFF064E3B),
    error = PocketOpsColors.CriticalCoral,
    onError = Color.White,
    errorContainer = PocketOpsColors.CriticalCoralContainerLight,
    onErrorContainer = Color(0xFF881337),
    background = PocketOpsColors.WarmSand,
    onBackground = Color(0xFF14161D),
    surface = Color.White,
    onSurface = Color(0xFF14161D),
    surfaceVariant = PocketOpsColors.WarmSandContainer,
    onSurfaceVariant = Color(0xFF4B505E),
    outline = PocketOpsColors.HairlineLight
)

private val DarkColorScheme = darkColorScheme(
    primary = PocketOpsColors.IndigoSoftDark,
    onPrimary = Color(0xFF1E1B4B),
    primaryContainer = PocketOpsColors.IndigoContainerDark,
    onPrimaryContainer = PocketOpsColors.IndigoSoftDark,
    secondary = PocketOpsColors.ActionMintDark,
    onSecondary = Color(0xFF022C22),
    secondaryContainer = PocketOpsColors.ActionMintContainerDark,
    onSecondaryContainer = PocketOpsColors.ActionMintDark,
    error = PocketOpsColors.CriticalCoralDark,
    onError = Color(0xFF4C0519),
    errorContainer = PocketOpsColors.CriticalCoralContainerDark,
    onErrorContainer = Color(0xFFFDA4AF),
    background = PocketOpsColors.DarkCanvas,
    onBackground = Color(0xFFF1F3F9),
    surface = PocketOpsColors.DarkSurface,
    onSurface = Color(0xFFF1F3F9),
    surfaceVariant = PocketOpsColors.DarkSurfaceVariant,
    onSurfaceVariant = Color(0xFFA6ADBE),
    outline = PocketOpsColors.HairlineDark
)

val MonoTabularStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontFeatureSettings = "tnum",
    fontWeight = FontWeight.Medium
)

private val PocketOpsTypography = Typography(
    headlineSmall = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.3).sp
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    titleSmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelSmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        lineHeight = 14.sp
    )
)

@Composable
fun PocketOpsTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val scheme = if (darkTheme) DarkColorScheme else LightColorScheme
    MaterialTheme(
        colorScheme = scheme,
        typography = PocketOpsTypography,
        content = content
    )
}
