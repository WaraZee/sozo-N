package com.example.focusguardv2.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

internal val StudyBlue = Color(0xFF168DE2)
internal val StudyWash = Color(0xFFEFF8FF)
internal val StudyGold = Color(0xFF8B530B)
internal val StudyGoldWash = Color(0xFFFFF2DB)

private val palette = lightColorScheme(
    primary = Color(0xFF096AB1),
    onPrimary = Color.White,
    primaryContainer = StudyWash,
    onPrimaryContainer = Color(0xFF0B416E),
    secondaryContainer = Color(0xFFDDEFFF),
    onSecondaryContainer = Color(0xFF164B77),
    tertiary = StudyGold,
    tertiaryContainer = StudyGoldWash,
    onTertiaryContainer = Color(0xFF573200),
    background = Color(0xFFF5F8FC),
    onBackground = Color(0xFF13263B),
    surface = Color.White,
    onSurface = Color(0xFF13263B),
    surfaceVariant = Color(0xFFF0F5FA),
    onSurfaceVariant = Color(0xFF4B6075),
    outline = Color(0xFF6E859B),
    outlineVariant = Color(0xFFD9E4EF),
    surfaceContainerHighest = Color(0xFFE7F0F8),
)

private val studyTypography = Typography(
    headlineSmall = TextStyle(fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold),
    titleLarge = TextStyle(fontSize = 21.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 26.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 22.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 18.sp),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium),
)

@Composable
fun FocusGuardV2Theme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = palette, typography = studyTypography, content = content)
}
