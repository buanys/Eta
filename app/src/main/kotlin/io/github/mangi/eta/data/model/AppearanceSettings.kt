package io.github.mangi.eta.data.model

import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

const val MIN_APPEARANCE_DENSITY_SCALE = 0.75f
const val MAX_APPEARANCE_DENSITY_SCALE = 1.20f
const val DEFAULT_APPEARANCE_DENSITY_SCALE = 1f

fun normalizeAppearanceDensityScale(value: Float): Float {
    if (!value.isFinite()) return DEFAULT_APPEARANCE_DENSITY_SCALE
    val clamped = value.coerceIn(MIN_APPEARANCE_DENSITY_SCALE, MAX_APPEARANCE_DENSITY_SCALE)
    return (clamped * 100f).roundToInt() / 100f
}

@Serializable
data class AppearanceSettings(
    val themeMode: AppearanceThemeMode = AppearanceThemeMode.SYSTEM,
    val monetEnabled: Boolean = false,
    val paletteStyle: AppearancePaletteStyle = AppearancePaletteStyle.TONAL_SPOT,
    val accentColor: AppearanceAccentColor = AppearanceAccentColor.SYSTEM,
    val pureBlackEnabled: Boolean = false,
    val progressiveBlurEnabled: Boolean = true,
    val swipeDismissEnabled: Boolean = true,
    val predictiveBackEnabled: Boolean = true,
    val densityScale: Float = DEFAULT_APPEARANCE_DENSITY_SCALE,
    val appIconId: String = "default",
    val chatChromeStyle: ChatChromeStyle = ChatChromeStyle.FLAT_MINIMAL,
    val enterToSendEnabled: Boolean = false,
    val showMessageTimestamp: Boolean = false,
    val emptyStateSuggestionMode: EmptyStateSuggestionMode = EmptyStateSuggestionMode.SMART,
    val hideEmptyStateGreeting: Boolean = false,
    val customQuickPrompts: List<CustomQuickPrompt> = emptyList(),
    val dailyTokenBudget: Long = 0L,
)

@Serializable
enum class AppearanceThemeMode(val persistedValue: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark");

    companion object {
        fun fromPersistedValue(value: String?): AppearanceThemeMode =
            entries.firstOrNull { it.persistedValue == value } ?: SYSTEM
    }
}

@Serializable
enum class AppearancePaletteStyle(val persistedValue: String) {
    TONAL_SPOT("tonal_spot"),
    NEUTRAL("neutral"),
    VIBRANT("vibrant"),
    EXPRESSIVE("expressive"),
    RAINBOW("rainbow"),
    FRUIT_SALAD("fruit_salad"),
    MONOCHROME("monochrome"),
    FIDELITY("fidelity"),
    CONTENT("content"),
    CMF("cmf");

    companion object {
        fun fromPersistedValue(value: String?): AppearancePaletteStyle =
            entries.firstOrNull { it.persistedValue == value } ?: TONAL_SPOT
    }
}

@Serializable
enum class AppearanceAccentColor(val persistedValue: String) {
    SYSTEM("system"),
    BLUE("blue"),
    PURPLE("purple"),
    PINK("pink"),
    RED("red"),
    ORANGE("orange"),
    YELLOW("yellow"),
    GREEN("green"),
    TEAL("teal");

    companion object {
        fun fromPersistedValue(value: String?): AppearanceAccentColor =
            entries.firstOrNull { it.persistedValue == value } ?: SYSTEM
    }
}

@Serializable
enum class ChatChromeStyle(val persistedValue: String) {
    FLAT_MINIMAL("flat_minimal"),
    LIQUID_GLASS("liquid_glass");

    companion object {
        fun fromPersistedValue(value: String?): ChatChromeStyle =
            entries.firstOrNull { it.persistedValue == value } ?: FLAT_MINIMAL
    }
}

@Serializable
enum class EmptyStateSuggestionMode(val persistedValue: String) {
    SMART("smart"),
    CUSTOM("custom"),
    HIDDEN("hidden");

    companion object {
        fun fromPersistedValue(value: String?): EmptyStateSuggestionMode =
            entries.firstOrNull { it.persistedValue == value } ?: SMART
    }
}

@Serializable
data class CustomQuickPrompt(
    val id: String,
    val title: String,
    val prompt: String,
    val sendImmediately: Boolean = false,
)
