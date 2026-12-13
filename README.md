# Save Editor

Editor file save offline. Jetpack Compose, Material 3 Expressive 1.5.0, AGP 9.5.3, Gradle 9.6.0, JDK 17.

- APK: tab Releases atau artifact di Actions, ditandatangani testkey AOSP (kunci publik, bukan untuk distribusi resmi).
- Update in-app membaca GitHub Releases, jadi repo (atau repo rilis) harus publik.
- Build lokal: sediakan `testkey.p12` di root (langkahnya ada di workflow), lalu `gradle :app:assembleRelease`.
