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

val PakChoobGreen = Color(0xFF1B4332)
val PakChoobGreenLight = Color(0xFF2D6A4F)
val PakChoobTeal = Color(0xFF1D4E5F)
val PakChoobWood = Color(0xFF7F4F24)
val PakChoobCream = Color(0xFFF6F8FA)
val PakChoobSand = Color(0xFFF2ECE1)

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
    secondary = PakChoobWood,
    onSecondary = Color.White,
    background = PakChoobCream,
    surface = Color.White,
    surfaceVariant = PakChoobSand
)
