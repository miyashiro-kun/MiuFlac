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
    SOURCE("Ikuti lagu asli (bawaan)", null),
    QUIET("-16 LUFS (lebih lembut)", -16.0),
    NORMAL("-14 LUFS", -14.0),
    LOUD("-11 LUFS (lebih keras)", -11.0),
    OFF("Mati", null),
}

enum class OutFormat(val label: String, val ext: String, val mime: String, val lossy: Boolean) {
    FLAC("FLAC", "flac", "audio/flac", false),
    WAV("WAV", "wav", "audio/x-wav", false),
    M4A("M4A (AAC)", "m4a", "audio/mp4", true),
    OPUS("Opus", "ogg", "audio/ogg", true),
    MP3("MP3", "mp3", "audio/mpeg", true),
    AAC("AAC", "aac", "audio/aac", true),
    AIFF("AIFF", "aiff", "audio/x-aiff", false),
    AMR("AMR-WB (suara)", "amr", "audio/amr-wb", true);

    /** Sample rate the encoder accepts. */
    fun rate(source: Int) = when { this == OPUS -> 48000; this == AMR -> 16000; lossy && source > 48000 -> 48000; else -> source }
}

enum class Bitrate(val kbps: Int) { K128(128), K192(192), K256(256), K320(320) }

enum class BitDepth(val label: String, val bits: Int) { B16("16-bit", 16), B24("24-bit (bawaan)", 24) }

enum class Naming(val label: String, val pattern: String) {
    SOURCE("Nama asli", "{nama}"),
    ARTIST_TITLE("Artis - Judul", "{artis} - {judul}"),
    TRACK_TITLE("Nomor - Judul", "{nomor} - {judul}");

    /** Falls back to the source name when a needed tag is missing. */
    fun name(source: String, tags: Tags): String {
        val t = tags.fields.toMap()
        val values = mapOf("{nama}" to source, "{artis}" to t["ARTIST"], "{judul}" to t["TITLE"],
            "{nomor}" to t["TRACKNUMBER"]?.substringBefore('/')?.padStart(2, '0'))
        var out = pattern
        for ((k, v) in values) if (k in out) out = out.replace(k, v ?: return source)
        return out.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().take(120).ifEmpty { source }
    }
}

enum class ThemeMode(val label: String) { SYSTEM("Ikut sistem"), LIGHT("Terang"), DARK("Gelap") }

data class Settings(
    val preset: Preset = Preset.STANDARD,
    val loudness: Loudness = Loudness.SOURCE,
    val copyTags: Boolean = true,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val folder: Uri? = null,
    val format: OutFormat = OutFormat.FLAC,
    val bitrate: Bitrate = Bitrate.K256,
    val depth: BitDepth = BitDepth.B24,
    val naming: Naming = Naming.SOURCE,
) {
    fun save(ctx: Context) {
        prefs(ctx).edit()
            .putString("preset", preset.name)
            .putString("loudness", loudness.name)
            .putBoolean("copyTags", copyTags)
            .putString("theme", theme.name)
            .putString("folder", folder?.toString())
            .putString("depth", depth.name)
            .putString("naming", naming.name)
            .putString("format", format.name)
            .putString("bitrate", bitrate.name)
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
                format = pick(p.getString("format", null), d.format),
                bitrate = pick(p.getString("bitrate", null), d.bitrate),
                depth = pick(p.getString("depth", null), d.depth),
                naming = pick(p.getString("naming", null), d.naming),
            )
        }
    }
}
