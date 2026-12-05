package com.useinoski.gallerycleanup.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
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

// Tahir means pure. The palette is clear water: a bright surface teal, a
// deeper sea blue, and a dark ink that reads as deep water.
private val WaterBright = Color(0xFF0AA6C8)
private val WaterDeep = Color(0xFF06688E)
private val WaterMist = Color(0xFFE3F3F8)
private val DeepInk = Color(0xFF0B2733)
private val InkMuted = Color(0xFF4B6670)
private val NightSea = Color(0xFF061820)
private val NightCard = Color(0xFF0D2630)
private val NightInk = Color(0xFFE4F2F6)

private val LightColors = lightColorScheme(
    primary = WaterDeep,
    onPrimary = Color.White,
    primaryContainer = WaterMist,
    onPrimaryContainer = WaterDeep,
    secondary = DeepInk,
    onSecondary = Color.White,
    secondaryContainer = WaterMist,
    onSecondaryContainer = DeepInk,
    // tertiary and tertiaryContainer are the top and bottom of the water
    // band on Home and Review (a vertical gradient). Text on it is onTertiary.
    tertiary = WaterBright,
    onTertiary = Color.White,
    tertiaryContainer = WaterDeep,
    onTertiaryContainer = Color.White,
    background = Color.White,
    onBackground = DeepInk,
    surface = Color.White,
    onSurface = DeepInk,
    surfaceVariant = WaterMist,
    onSurfaceVariant = InkMuted,
    outlineVariant = Color(0xFFD3E7EE),
    // Cards and dialogs read these. Without them Material falls back to its
    // own lavender greys.
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF6FBFC),
    surfaceContainer = Color(0xFFF0F8FA),
    surfaceContainerHigh = WaterMist,
    surfaceContainerHighest = WaterMist,
    error = Color(0xFFB3261E),
    onError = Color.White,
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF5FD0EA),
    onPrimary = NightSea,
    primaryContainer = Color(0xFF0E3A4A),
    onPrimaryContainer = Color(0xFFBFEFFA),
    secondary = NightInk,
    onSecondary = NightSea,
    secondaryContainer = Color(0xFF0E3A4A),
    onSecondaryContainer = NightInk,
    tertiary = Color(0xFF0B5E74),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFF07364A),
    onTertiaryContainer = Color.White,
    background = NightSea,
    onBackground = NightInk,
    surface = NightCard,
    onSurface = NightInk,
    surfaceVariant = Color(0xFF123240),
    onSurfaceVariant = Color(0xFFA9C4CC),
    outlineVariant = Color(0xFF1C4352),
    surfaceContainerLowest = NightSea,
    surfaceContainerLow = Color(0xFF0A202A),
    surfaceContainer = NightCard,
    surfaceContainerHigh = Color(0xFF102D38),
    surfaceContainerHighest = Color(0xFF123240),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
)

private val GalleryTypography = Typography(
    displayLarge = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 84.sp,
        lineHeight = 88.sp,
        letterSpacing = (-3).sp,
    ),
    headlineLarge = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 36.sp,
        lineHeight = 42.sp,
        letterSpacing = (-0.5).sp,
    ),
    headlineSmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 20.sp,
        lineHeight = 26.sp,
    ),
    bodyLarge = TextStyle(
        fontSize = 17.sp,
        lineHeight = 26.sp,
    ),
    labelLarge = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.2.sp,
    ),
)

private val GalleryShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
)

@Composable
fun GalleryTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    MaterialTheme(
        colorScheme = if (dark) DarkColors else LightColors,
        typography = GalleryTypography,
        shapes = GalleryShapes,
        content = content,
    )
}
