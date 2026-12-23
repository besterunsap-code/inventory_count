package ir.pakchoob.inventory.ui

import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import ir.pakchoob.inventory.R

// Exact Pak Choob Brand Identity (#469080 sampled directly from official PC logo)
val PakChoobGreen = Color(0xFF2F6E61)      // Deep teal-green for crisp headers & strong contrast
val PakChoobTeal = Color(0xFF469080)       // Official Pak Choob logo teal-green
val PakChoobSoft = Color(0xFFE7F4F1)       // Soft mint-teal card surface tint
val PakChoobWood = Color(0xFF7F4F24)       // Warm walnut wood secondary accent
val PakChoobCream = Color(0xFFF6F8F7)      // Clean off-white app canvas
val PakChoobSand = Color(0xFFF3EEE6)       // Warm sand neutral container

val ConflictRed = Color(0xFFDC2626)
val ConflictRedBg = Color(0xFFFEE2E2)
val RecountOrange = Color(0xFFEA580C)
val RecountOrangeBg = Color(0xFFFFEDD5)
val UncountedBlue = Color(0xFF2563EB)
val UncountedBlueBg = Color(0xFFDBEAFE)
val WarnAmber = Color(0xFFB45309)
val WarnAmberBg = Color(0xFFFEF3C7)
val OkGreen = Color(0xFF15803D)
val OkGreenBg = Color(0xFFDCFCE7)

val PersianFontFamily = FontFamily(
    Font(R.font.app_font_regular, FontWeight.Normal),
    Font(R.font.app_font_medium, FontWeight.Medium),
    Font(R.font.app_font_bold, FontWeight.Bold)
)

val PakChoobTypography = Typography(
    displaySmall = TextStyle(fontFamily = PersianFontFamily, fontWeight = FontWeight.Bold, fontSize = 34.sp, lineHeight = 42.sp),
    headlineSmall = TextStyle(fontFamily = PersianFontFamily, fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 28.sp),
    titleLarge = TextStyle(fontFamily = PersianFontFamily, fontWeight = FontWeight.Bold, fontSize = 18.sp, lineHeight = 26.sp),
    titleMedium = TextStyle(fontFamily = PersianFontFamily, fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 22.sp),
    titleSmall = TextStyle(fontFamily = PersianFontFamily, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 19.sp),
    bodyLarge = TextStyle(fontFamily = PersianFontFamily, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontFamily = PersianFontFamily, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontFamily = PersianFontFamily, fontWeight = FontWeight.Normal, fontSize = 11.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontFamily = PersianFontFamily, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 18.sp),
    labelMedium = TextStyle(fontFamily = PersianFontFamily, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontFamily = PersianFontFamily, fontWeight = FontWeight.Normal, fontSize = 10.sp, lineHeight = 14.sp)
)

val PakChoobColorScheme = lightColorScheme(
    primary = PakChoobGreen,
    onPrimary = Color.White,
    secondary = PakChoobTeal,
    onSecondary = Color.White,
    tertiary = PakChoobWood,
    background = PakChoobCream,
    surface = Color.White,
    surfaceVariant = PakChoobSand
)
