# MiuFlac

Aplikasi Android untuk mengonversi lagu ke FLAC, WAV, M4A, atau Opus, dengan pilihan penyempurnaan suara. Semua diproses di HP.

## Fitur

- Konversi banyak file sekaligus, tetap berjalan saat aplikasi ditutup.
- Preset **Asli**, **Ringan**, **Standar**, dan **Kuat**.
- Pengolahan adaptif: de-clipping, EQ sesuai kebutuhan lagu, perbaikan stereo, penegas transien, pemulih nada tinggi yang terpotong, dan limiter.
- Target loudness: ikuti lagu asli, -16, -14, -11 LUFS, atau mati.
- Output FLAC atau WAV (16/24-bit), MP3, M4A, AAC atau Opus (128-320 kbps; Opus perlu Android 10), AIFF, dan AMR-WB untuk suara.
- Pola nama file: nama asli, Artis - Judul, atau Nomor - Judul.
- Menyalin tag dan cover art (FLAC).
- Riwayat dengan perbandingan sebelum dan sesudah (spektrum, gelombang, loudness, true peak).
- Pemutar dengan seek bar untuk membandingkan lagu asli dan hasil.
- Tema terang, gelap, atau mengikuti sistem.

## Catatan

- Mengubah MP3 ke FLAC tidak mengembalikan kualitas yang sudah hilang. Nada tinggi yang dipulihkan adalah detail buatan.
- Preset **Asli** hanya mengonversi, tanpa efek.
- Hasil disimpan di `Music/MiuFlac` atau folder pilihanmu.
- Memerlukan Android 8.0 atau lebih baru.
- MP3 dibuat dengan LAME (lisensi LGPL, https://lame.sourceforge.io).
