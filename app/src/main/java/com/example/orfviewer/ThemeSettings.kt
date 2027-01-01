package com.example.orfviewer

import android.content.Context
import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

enum class ThemeMode(@StringRes val labelRes: Int) {
    SYSTEM(R.string.theme_system),
    LIGHT(R.string.theme_light),
    DARK(R.string.theme_dark)
}

enum class ViewMode {
    GRID,
    LIST
}

enum class DarkBackgroundStyle(
    @StringRes val labelRes: Int,
    val background: Color,
    val surfaceVariant: Color,
    val outline: Color
) {
    NAVY(
        labelRes = R.string.dark_bg_navy,
        background = Color(0xFF0D1321),
        surfaceVariant = Color(0xFF1B263B),
        outline = Color(0xFF334155)
    ),
    AMOLED(
        labelRes = R.string.dark_bg_amoled,
        background = Color(0xFF000000),
        surfaceVariant = Color(0xFF141820),
        outline = Color(0xFF2A313D)
    )
}

enum class AccentPalette(
    @StringRes val labelRes: Int,
    val swatchColor: Color,
    val darkPrimary: Color,
    val darkOnPrimary: Color,
    val darkContainer: Color,
    val darkOnContainer: Color,
    val lightPrimary: Color,
    val lightOnPrimary: Color,
    val lightContainer: Color,
    val lightOnContainer: Color
) {
    OCEAN_BLUE(
        labelRes = R.string.accent_ocean_blue,
        swatchColor = Color(0xFF1565C0),
        darkPrimary = Color(0xFF60A5FA),
        darkOnPrimary = Color(0xFF0A192F),
        darkContainer = Color(0xFF1E3A5F),
        darkOnContainer = Color(0xFFD6E6FF),
        lightPrimary = Color(0xFF1565C0),
        lightOnPrimary = Color(0xFFFFFFFF),
        lightContainer = Color(0xFFDBEAFE),
        lightOnContainer = Color(0xFF0F294A)
    ),
    AMBER(
        labelRes = R.string.accent_amber,
        swatchColor = Color(0xFFF5A623),
        darkPrimary = Color(0xFFFFCA28),
        darkOnPrimary = Color(0xFF241A00),
        darkContainer = Color(0xFF4A3500),
        darkOnContainer = Color(0xFFFFE7A3),
        lightPrimary = Color(0xFFB4690E),
        lightOnPrimary = Color(0xFFFFFFFF),
        lightContainer = Color(0xFFFFECC7),
        lightOnContainer = Color(0xFF3B2200)
    ),
    EMERALD(
        labelRes = R.string.accent_emerald,
        swatchColor = Color(0xFF0F766E),
        darkPrimary = Color(0xFF2DD4BF),
        darkOnPrimary = Color(0xFF042F2E),
        darkContainer = Color(0xFF134E4A),
        darkOnContainer = Color(0xFFCCFBF1),
        lightPrimary = Color(0xFF0F766E),
        lightOnPrimary = Color(0xFFFFFFFF),
        lightContainer = Color(0xFFCCFBF1),
        lightOnContainer = Color(0xFF083834)
    ),
    SLATE(
        labelRes = R.string.accent_slate,
        swatchColor = Color(0xFF475569),
        darkPrimary = Color(0xFFCBD5E1),
        darkOnPrimary = Color(0xFF0F172A),
        darkContainer = Color(0xFF334155),
        darkOnContainer = Color(0xFFF1F5F9),
        lightPrimary = Color(0xFF334155),
        lightOnPrimary = Color(0xFFFFFFFF),
        lightContainer = Color(0xFFE2E8F0),
        lightOnContainer = Color(0xFF0F172A)
    ),
    COPPER(
        labelRes = R.string.accent_copper,
        swatchColor = Color(0xFFC2410C),
        darkPrimary = Color(0xFFFB923C),
        darkOnPrimary = Color(0xFF2B1002),
        darkContainer = Color(0xFF5A2308),
        darkOnContainer = Color(0xFFFFE4D1),
        lightPrimary = Color(0xFFC2410C),
        lightOnPrimary = Color(0xFFFFFFFF),
        lightContainer = Color(0xFFFFE4D1),
        lightOnContainer = Color(0xFF431407)
    ),
    DYNAMIC(
        labelRes = R.string.accent_dynamic,
        swatchColor = Color(0xFF38BDF8),
        darkPrimary = Color(0xFF60A5FA),
        darkOnPrimary = Color(0xFF0A192F),
        darkContainer = Color(0xFF1E3A5F),
        darkOnContainer = Color(0xFFD6E6FF),
        lightPrimary = Color(0xFF1565C0),
        lightOnPrimary = Color(0xFFFFFFFF),
        lightContainer = Color(0xFFDBEAFE),
        lightOnContainer = Color(0xFF0F294A)
    )
}

data class AppThemeConfig(
    val mode: ThemeMode = ThemeMode.SYSTEM,
    val accent: AccentPalette = AccentPalette.OCEAN_BLUE,
    val darkBg: DarkBackgroundStyle = DarkBackgroundStyle.NAVY,
    val viewMode: ViewMode = ViewMode.GRID,
    val saveDirPath: String = ""
)

object ThemePreferences {
    private const val PREFS_NAME = "orf_viewer_theme_prefs"
    private const val KEY_MODE = "theme_mode"
    private const val KEY_ACCENT = "accent_palette"
    private const val KEY_DARK_BG = "dark_bg_style"
    private const val KEY_VIEW_MODE = "view_mode"
    private const val KEY_SAVE_DIR = "save_dir_path"

    fun load(context: Context): AppThemeConfig {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val mode = prefs.getString(KEY_MODE, null)
            ?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
            ?: ThemeMode.SYSTEM
        val accent = prefs.getString(KEY_ACCENT, null)
            ?.let { runCatching { AccentPalette.valueOf(it) }.getOrNull() }
            ?: AccentPalette.OCEAN_BLUE
        val darkBg = prefs.getString(KEY_DARK_BG, null)
            ?.let { runCatching { DarkBackgroundStyle.valueOf(it) }.getOrNull() }
            ?: DarkBackgroundStyle.NAVY
        val viewMode = prefs.getString(KEY_VIEW_MODE, null)
            ?.let { runCatching { ViewMode.valueOf(it) }.getOrNull() }
            ?: ViewMode.GRID
        val saveDirPath = prefs.getString(KEY_SAVE_DIR, "").orEmpty()
        return AppThemeConfig(
            mode = mode,
            accent = accent,
            darkBg = darkBg,
            viewMode = viewMode,
            saveDirPath = saveDirPath
        )
    }

    fun save(context: Context, config: AppThemeConfig) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MODE, config.mode.name)
            .putString(KEY_ACCENT, config.accent.name)
            .putString(KEY_DARK_BG, config.darkBg.name)
            .putString(KEY_VIEW_MODE, config.viewMode.name)
            .putString(KEY_SAVE_DIR, config.saveDirPath)
            .apply()
    }
}

fun buildAppColorScheme(
    context: Context,
    config: AppThemeConfig,
    darkTheme: Boolean
): ColorScheme {
    if (config.accent == AccentPalette.DYNAMIC && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val dyn = if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        return if (darkTheme && config.darkBg == DarkBackgroundStyle.AMOLED) {
            dyn.copy(background = Color.Black, surface = Color.Black)
        } else {
            dyn
        }
    }

    val p = config.accent
    return if (darkTheme) {
        darkColorScheme(
            primary = p.darkPrimary,
            onPrimary = p.darkOnPrimary,
            primaryContainer = p.darkContainer,
            onPrimaryContainer = p.darkOnContainer,
            secondary = p.darkPrimary,
            onSecondary = p.darkOnPrimary,
            secondaryContainer = p.darkContainer,
            onSecondaryContainer = p.darkOnContainer,
            background = config.darkBg.background,
            onBackground = Color(0xFFF1F5F9),
            surface = config.darkBg.background,
            onSurface = Color(0xFFF1F5F9),
            surfaceVariant = config.darkBg.surfaceVariant,
            onSurfaceVariant = Color(0xFF94A3B8),
            outline = config.darkBg.outline
        )
    } else {
        lightColorScheme(
            primary = p.lightPrimary,
            onPrimary = p.lightOnPrimary,
            primaryContainer = p.lightContainer,
            onPrimaryContainer = p.lightOnContainer,
            secondary = p.lightPrimary,
            onSecondary = p.lightOnPrimary,
            secondaryContainer = p.lightContainer,
            onSecondaryContainer = p.lightOnContainer,
            background = Color(0xFFF8FAFC),
            onBackground = Color(0xFF0F172A),
            surface = Color(0xFFF8FAFC),
            onSurface = Color(0xFF0F172A),
            surfaceVariant = Color(0xFFE8EEF5),
            onSurfaceVariant = Color(0xFF475569),
            outline = Color(0xFFCBD5E1)
        )
    }
}
