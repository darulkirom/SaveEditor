# Save Editor

Editor file save offline untuk Android. Jetpack Compose, Material 3 Expressive 1.5.0, AGP 9.5.3, Gradle 9.6.0, JDK 17.

Semua format dibaca dan ditulis di perangkat. Isi file tidak pernah dikirim ke server mana pun.

## Format yang didukung

- JSON, XML PlayerPrefs (Unity), INI / Key=Value
- Base64, GZip, Zlib (bisa berlapis), teks UTF-16 dengan BOM
- RPG Maker MV (`.rpgsave`, LZString), RPG Maker MZ (`.rmmzsave`)
- RPG Maker XP/VX/Ace (`.rxdata`, `.rvdata`, `.rvdata2`) dan Ruby Marshal lain
- Unity `.dat` (.NET BinaryFormatter)

Tidak didukung: file terenkripsi (misalnya Easy Save dengan password), Ren'Py, SQLite, Java serialization.

## Fitur editor

- Nilai dikelompokkan per grup, plus kartu "Semua nilai".
- Pencarian lintas grup (nama, grup, atau nilai) dan filter jenis: angka, teks, saklar, sudah diubah.

## Build dan rilis

- APK: tab Releases atau artifact di Actions, ditandatangani testkey AOSP (kunci publik, bukan untuk distribusi resmi).
- Update in-app membaca GitHub Releases, jadi repo (atau repo rilis) harus publik.
- Build lokal: sediakan `testkey.p12` di root (langkahnya ada di workflow), lalu `gradle :app:assembleRelease`.
