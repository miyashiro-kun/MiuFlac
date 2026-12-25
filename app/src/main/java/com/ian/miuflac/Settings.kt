package com.ian.miuflac

import android.content.Context
import android.net.Uri

enum class Preset(val label: String, val note: String, val amount: Float) {
    ORIGINAL("Asli", "Hanya konversi ke FLAC, tanpa efek", 0f),
    LIGHT("Ringan", "Efek setengah kekuatan", 0.5f),
    STANDARD("Standar", "Pengolahan bawaan", 1f),
    STRONG("Kuat", "Efek 1,5 kali lebih kuat", 1.5f),
}

enum class Loudness(val label: String, val lufs: Double?) {
    QUIET("-16 LUFS (lebih lembut)", -16.0),
    NORMAL("-14 LUFS (bawaan)", -14.0),
    LOUD("-11 LUFS (lebih keras)", -11.0),
    OFF("Mati", null),
}

enum class ThemeMode(val label: String) { SYSTEM("Ikut sistem"), LIGHT("Terang"), DARK("Gelap") }

data class Settings(
    val preset: Preset = Preset.STANDARD,
    val loudness: Loudness = Loudness.NORMAL,
    val copyTags: Boolean = true,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val folder: Uri? = null,
) {
    fun save(ctx: Context) {
        prefs(ctx).edit()
            .putString("preset", preset.name)
            .putString("loudness", loudness.name)
            .putBoolean("copyTags", copyTags)
            .putString("theme", theme.name)
            .putString("folder", folder?.toString())
            .apply()
    }

    companion object {
        private fun prefs(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

        private inline fun <reified T : Enum<T>> pick(name: String?, default: T): T =
            enumValues<T>().firstOrNull { it.name == name } ?: default

        fun load(ctx: Context): Settings {
            val p = prefs(ctx)
            val d = Settings()
            return Settings(
                pick(p.getString("preset", null), d.preset),
                pick(p.getString("loudness", null), d.loudness),
                p.getBoolean("copyTags", d.copyTags),
                pick(p.getString("theme", null), d.theme),
                p.getString("folder", null)?.let(Uri::parse),
            )
        }
    }
}
