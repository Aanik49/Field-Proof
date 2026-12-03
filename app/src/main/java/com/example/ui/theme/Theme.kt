package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val FieldProofDarkColorScheme = darkColorScheme(
    primary = SignalAmber,
    onPrimary = OnSignalAmber,
    primaryContainer = SignalAmberContainer,
    onPrimaryContainer = SignalAmberLight,
    secondary = EmeraldVerify,
    onSecondary = OnEmeraldVerify,
    secondaryContainer = EmeraldContainer,
    onSecondaryContainer = EmeraldVerify,
    tertiary = CyanOptics,
    onTertiary = OnCyanOptics,
    tertiaryContainer = CyanContainer,
    onTertiaryContainer = CyanOptics,
    background = ObsidianCarbon,
    onBackground = TitaniumWhite,
    surface = ObsidianCarbon,
    onSurface = TitaniumWhite,
    surfaceVariant = MachinedSlate,
    onSurfaceVariant = CoolSteel,
    surfaceContainerLowest = ObsidianCarbon,
    surfaceContainerLow = MachinedSlate,
    surfaceContainer = AnodizedGraphite,
    surfaceContainerHigh = BrushedAlloy,
    outline = HairlineSteel,
    outlineVariant = AnodizedGraphite,
    error = CrimsonAlert,
    onError = TitaniumWhite,
    errorContainer = CrimsonContainer,
    onErrorContainer = CrimsonAlert
)

private val FieldProofLightColorScheme = lightColorScheme(
    primary = AmberDeep,
    onPrimary = DaylightCard,
    primaryContainer = AmberSoftBg,
    onPrimaryContainer = OnSignalAmber,
    secondary = EmeraldDeep,
    onSecondary = DaylightCard,
    secondaryContainer = EmeraldSoftBg,
    onSecondaryContainer = OnEmeraldVerify,
    tertiary = CyanOptics,
    onTertiary = DaylightCard,
    background = DaylightPaper,
    onBackground = DaylightInk,
    surface = DaylightCard,
    onSurface = DaylightInk,
    surfaceVariant = DaylightSurfaceVar,
    onSurfaceVariant = DaylightSubtle,
    outline = HairlineSteel,
    error = CrimsonAlert,
    onError = DaylightCard
)

val FieldProofShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun FieldProofTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) FieldProofDarkColorScheme else FieldProofLightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = FieldProofShapes,
        content = content
    )
}
