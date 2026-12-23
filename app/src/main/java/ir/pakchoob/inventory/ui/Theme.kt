package ir.pakchoob.inventory.ui

import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import ir.pakchoob.inventory.R

data class AppPalette(
    val isDark: Boolean,
    val primary: Color,          // Forest green (v2) / bright forest emerald (dark)
    val primaryAccent: Color,    // Deep teal (v2) / bright teal (dark)
    val headerBg: Color,         // Top bar background
    val headerSubText: Color,
    val wood: Color,             // Warm walnut wood
    val canvas: Color,           // Screen background
    val card: Color,             // Elevated card background
    val sand: Color,             // Warm sand / highlight container
    val inputBg: Color,          // TextField / stepper box background
    val border: Color,
    val divider: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val conflictRed: Color,
    val conflictRedBg: Color,
    val recountOrange: Color,
    val recountOrangeBg: Color,
    val uncountedBlue: Color,
    val uncountedBlueBg: Color,
    val warnAmber: Color,
    val warnAmberBg: Color,
    val okGreen: Color,
    val okGreenBg: Color,
    val manualPurple: Color,
    val manualPurpleBg: Color
)

// Exact v2 Color Identity (loved by user!)
val LightAppPalette = AppPalette(
    isDark = false,
    primary = Color(0xFF1B4332),
    primaryAccent = Color(0xFF1D4E5F),
    headerBg = Color(0xFF1B4332),
    headerSubText = Color(0xFFD8F3DC),
    wood = Color(0xFF7F4F24),
    canvas = Color(0xFFF6F8FA),
    card = Color(0xFFFFFFFF),
    sand = Color(0xFFF2ECE1),
    inputBg = Color(0xFFF8FAFC),
    border = Color(0xFFE2E8F0),
    divider = Color(0xFFF1F5F9),
    textPrimary = Color(0xFF0F172A),
    textSecondary = Color(0xFF475569),
    textMuted = Color(0xFF64748B),
    conflictRed = Color(0xFFDC2626),
    conflictRedBg = Color(0xFFFEE2E2),
    recountOrange = Color(0xFFEA580C),
    recountOrangeBg = Color(0xFFFFEDD5),
    uncountedBlue = Color(0xFF2563EB),
    uncountedBlueBg = Color(0xFFDBEAFE),
    warnAmber = Color(0xFFB45309),
    warnAmberBg = Color(0xFFFEF3C7),
    okGreen = Color(0xFF15803D),
    okGreenBg = Color(0xFFDCFCE7),
    manualPurple = Color(0xFF7C3AED),
    manualPurpleBg = Color(0xFFEDE9FE)
)

// Sleek Warehouse Dark Mode Palette (comfortable in dim aisles, saves battery)
val DarkAppPalette = AppPalette(
    isDark = true,
    primary = Color(0xFF52B788),
    primaryAccent = Color(0xFF4EA8B8),
    headerBg = Color(0xFF132A20),
    headerSubText = Color(0xFFB7E4C7),
    wood = Color(0xFFDDA15E),
    canvas = Color(0xFF0F1518),
    card = Color(0xFF182226),
    sand = Color(0xFF212E33),
    inputBg = Color(0xFF121B1F),
    border = Color(0xFF2D3E45),
    divider = Color(0xFF243238),
    textPrimary = Color(0xFFF1F5F9),
    textSecondary = Color(0xFFCBD5E1),
    textMuted = Color(0xFF94A3B8),
    conflictRed = Color(0xFFFCA5A5),
    conflictRedBg = Color(0xFF451A1A),
    recountOrange = Color(0xFFFDBA74),
    recountOrangeBg = Color(0xFF432510),
    uncountedBlue = Color(0xFF93C5FD),
    uncountedBlueBg = Color(0xFF172B4D),
    warnAmber = Color(0xFFFCD34D),
    warnAmberBg = Color(0xFF3E2D0F),
    okGreen = Color(0xFF86EFAC),
    okGreenBg = Color(0xFF143523),
    manualPurple = Color(0xFFC4B5FD),
    manualPurpleBg = Color(0xFF2E1E4A)
)

val LocalAppPalette = staticCompositionLocalOf { LightAppPalette }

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

fun pakChoobColorScheme(isDark: Boolean) = if (isDark) {
    darkColorScheme(
        primary = DarkAppPalette.primary,
        onPrimary = Color(0xFF0A1F16),
        secondary = DarkAppPalette.wood,
        onSecondary = Color(0xFF1F1205),
        background = DarkAppPalette.canvas,
        onBackground = DarkAppPalette.textPrimary,
        surface = DarkAppPalette.card,
        onSurface = DarkAppPalette.textPrimary,
        surfaceVariant = DarkAppPalette.sand,
        onSurfaceVariant = DarkAppPalette.textSecondary
    )
} else {
    lightColorScheme(
        primary = LightAppPalette.primary,
        onPrimary = Color.White,
        secondary = LightAppPalette.wood,
        onSecondary = Color.White,
        background = LightAppPalette.canvas,
        onBackground = LightAppPalette.textPrimary,
        surface = LightAppPalette.card,
        onSurface = LightAppPalette.textPrimary,
        surfaceVariant = LightAppPalette.sand,
        onSurfaceVariant = LightAppPalette.textSecondary
    )
}
