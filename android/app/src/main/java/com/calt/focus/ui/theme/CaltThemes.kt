package com.calt.focus.ui.theme

import androidx.compose.ui.graphics.Color

data class CaltTokens(
    val primary: Color,
    val onPrimary: Color,
    val secondary: Color,
    val background: Color,
    val card: Color,
    val foreground: Color,
    val muted: Color,
    val mutedForeground: Color,
    val accent: Color,
    val border: Color,
)

data class CaltThemePreset(
    val id: String,
    val label: String,
    val preferDark: Boolean,
    val dark: CaltTokens,
    val light: CaltTokens?,
)

private fun c(hex: String): Color {
    val raw = hex.trim()
    if (raw.startsWith("rgba")) {
        val nums = Regex("""[\d.]+""").findAll(raw).map { it.value.toFloat() }.toList()
        if (nums.size >= 4) {
            return Color(nums[0] / 255f, nums[1] / 255f, nums[2] / 255f, nums[3])
        }
    }
    val h = raw.removePrefix("#")
    val argb = when (h.length) {
        6 -> "FF$h"
        8 -> h
        else -> "FF000000"
    }
    return Color(argb.toLong(16))
}

private fun tokens(
    primary: String,
    background: String,
    card: String = "#111111",
    foreground: String = "#f5f5f7",
    onPrimary: String = "#ffffff",
    secondary: String = primary,
    muted: String = "#1a1a1a",
    mutedForeground: String = "#8e8e8a",
    accent: String = primary,
    border: String = "rgba(255,255,255,0.08)",
) = CaltTokens(
    primary = c(primary),
    onPrimary = c(onPrimary),
    secondary = c(secondary),
    background = c(background),
    card = c(card),
    foreground = c(foreground),
    muted = c(muted),
    mutedForeground = c(mutedForeground),
    accent = c(accent),
    border = c(border),
)

private fun lightFrom(dark: CaltTokens) = CaltTokens(
    primary = dark.primary,
    onPrimary = Color.White,
    secondary = dark.secondary,
    background = c("#f8f9fa"),
    card = Color.White,
    foreground = c("#191c1d"),
    muted = c("#edeeef"),
    mutedForeground = c("#5c5f6b"),
    accent = dark.accent,
    border = c("rgba(0,0,0,0.10)"),
)

object CaltThemes {
    val presets: List<CaltThemePreset> = listOf(
        CaltThemePreset(
            id = "focus-shell",
            label = "Focus",
            preferDark = false,
            dark = tokens(
                primary = "#0d7a70",
                onPrimary = "#f5fffd",
                secondary = "#8fd6cc",
                background = "#000000",
                card = "#111111",
                foreground = "#f2f2f0",
                muted = "#1a1a1a",
                mutedForeground = "#8e8e8a",
                accent = "#c47b3a",
                border = "rgba(255,255,255,0.08)",
            ),
            light = tokens(
                primary = "#0d7a70",
                onPrimary = "#ffffff",
                secondary = "#0d7a70",
                background = "#fafbfc",
                card = "#ffffff",
                foreground = "#111111",
                muted = "#edeeef",
                mutedForeground = "#5c5f6b",
                accent = "#c47b3a",
                border = "rgba(0,0,0,0.10)",
            ),
        ),
        CaltThemePreset(
            id = "nothing-mono",
            label = "Nothing Mono",
            preferDark = true,
            dark = tokens(
                primary = "#d71921",
                onPrimary = "#ffffff",
                secondary = "#d71921",
                background = "#000000",
                card = "#0b0b0c",
                foreground = "#ffffff",
                muted = "#141416",
                mutedForeground = "#8b8b90",
                accent = "#d71921",
                border = "rgba(255,255,255,0.12)",
            ),
            light = null,
        ),
        CaltThemePreset(
            id = "emerald",
            label = "Emerald",
            preferDark = false,
            dark = tokens("#10b981", "#050505", "#0c0c0c"),
            light = tokens("#10b981", "#fafbfc", "#ffffff", "#0a0a0b", border = "rgba(0,0,0,0.10)"),
        ),
        CaltThemePreset(
            id = "violet",
            label = "Violet",
            preferDark = false,
            dark = tokens("#8b5cf6", "#050505", "#0c0c0c"),
            light = tokens("#8b5cf6", "#fafbfc", "#ffffff", "#0a0a0b", border = "rgba(0,0,0,0.10)"),
        ),
        CaltThemePreset(
            id = "rose",
            label = "Rose",
            preferDark = false,
            dark = tokens("#f43f5e", "#050505", "#0c0c0c"),
            light = tokens("#f43f5e", "#fafbfc", "#ffffff", "#0a0a0b", border = "rgba(0,0,0,0.10)"),
        ),
        CaltThemePreset(
            id = "amber",
            label = "Amber",
            preferDark = false,
            dark = tokens("#f59e0b", "#050505", "#0c0c0c", onPrimary = "#451a03"),
            light = tokens("#f59e0b", "#fafbfc", "#ffffff", "#0a0a0b", onPrimary = "#451a03", border = "rgba(0,0,0,0.10)"),
        ),
    )

    /** Available live generative & static backgrounds. */
    val backgrounds: List<Pair<String, String>> = listOf(
        "solid" to "Solid",
        "aurora" to "Aurora",
        "dot-grid" to "Dot Grid",
        "flow-waves" to "Flow Waves",
        "constellation" to "Constellation",
        "karma-orb" to "Karma Orb",
        "shockwave" to "Shockwave",
        "lightning" to "Lightning Mesh",
    )

    fun byId(id: String): CaltThemePreset = presets.firstOrNull { it.id == id } ?: presets.first()

    fun tokensFor(id: String, dark: Boolean): CaltTokens {
        val preset = byId(id)
        return if (dark) preset.dark else preset.light ?: lightFrom(preset.dark)
    }
}
