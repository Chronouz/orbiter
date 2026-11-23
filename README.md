# Orbiter — Edge SLM Autonomous UI Agent for Android

**Program Studi**: S1 Teknik Informatika, Fakultas Ilmu Komputer, Universitas Sriwijaya  
**Fokus Penelitian**: Autonomous Agent Berbasis Small Language Model (SLM) dengan Semantic Accessibility Tree (SAT) Pruning  
**Target Hardware**: MediaTek Helio G99 / ARMv8-A (Android 13 / 14)  
**Target Aplikasi**: Resonance (`com.chronostudio.resonance`)

---

## 1. Konsep & Arsitektur Sistem

Orbiter adalah klien autonomous agent Android mandiri berwujud **Floating Bubble Overlay** yang berjalan di atas aplikasi Android lain untuk mengotomatisasi interaksi pengguna melalui bahasa alami (Natural Language):

```
+-------------------------------------------------------------+
| Layar Android (Resonance / App Foreground)                  |
|                                                             |
|   [ (O) Bubble ]  <-- Drag & drop ke tepi layar             |
|         | tap                                               |
|         v                                                   |
|   +--------------------------+                              |
|   | Floating Card Chat       |                              |
|   | History Percakapan       |                              |
|   | User: "Putar lagu"       |                              |
|   | Agent: "Sedang memutar"  |                              |
|   | [Chip 1] [Chip 2]        |                              |
|   | [Input prompt...] [Send] |                              |
|   +--------------------------+                              |
|         | minimize -> Kembali ke Bubble                     |
|         | maximize -> Buka Layar Penuh (Dashboard)          |
+-------------------------------------------------------------+
```

### 3 Status Tampilan UI (3 Visual States):
1. **Floating Bubble**:
   - Ikon lingkaran melayang ($60 \times 60\text{ dp}$) menggunakan `WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY`.
   - Dapat digeser (*drag and drop*) bebas ke tepi layar.
   - Ketukan cepat (*single tap*) membuka layar kartu mengambang (*Floating Card*).
2. **Floating Card (Chat Overlay)**:
   - Panel dialog mengambang semi-transparan ($340 \times 480\text{ dp}$).
   - Memuat riwayat chat percakapan, status telemetri model (Helio G99 / SAT Pruning), chip aksi cepat (*Quick Action Chips*), serta input teks perintah.
   - Tombol minimize memperkecil kembali menjadi bubble.
3. **Layar Penuh (MainActivity Dashboard)**:
   - Manajemen izin sistem (`SYSTEM_ALERT_WINDOW`, `BIND_ACCESSIBILITY_SERVICE`).
   - Pemilihan model SLM (Liquid AI LFM3 1.7B, Alibaba Qwen 3.5 2B, Google Gemma 4 E2B).
   - Saklar aktivasi SAT Pruning.

---

## 2. Persepsi UI & Eksekusi Aksesibilitas

Orbiter memanfaatkan Android `AccessibilityService` (`OrbiterAccessibilityService`) untuk mengendalikan antarmuka tanpa hak akses root:
1. **Persepsi Layar (`AccessibilityNodeInfo`)**: Mengambil pohon semantik aktif dari aplikasi target (`com.chronostudio.resonance`).
2. **SAT Pruning (`SatPruner.kt`)**: Memangkas node pembungkus layout non-interaktif secara lokal dengan traversal $\mathcal{O}(V+E)$, mereduksi token hingga **~70%**.
3. **Eksekusi Aksi**:
   - Peluncuran aplikasi via Intent `packageManager.getLaunchIntentForPackage(...)`.
   - Penekanan tombol via `targetNode.performAction(ACTION_CLICK)` atau `dispatchGesture()` berbasis koordinat presisi.

---

## 3. Izin Akses Android (Permissions)

| Izin | Alasan Teknis |
| :--- | :--- |
| `android.permission.SYSTEM_ALERT_WINDOW` | Menampilkan floating bubble dan floating card di atas aplikasi lain. |
| `android.permission.BIND_ACCESSIBILITY_SERVICE` | Membaca pohon elemen semantik dan menginjeksikan klik tanpa root. |
| `android.permission.FOREGROUND_SERVICE` | Mencegah OS mematikan service agent saat aplikasi target dibuka. |
| `android.permission.QUERY_ALL_PACKAGES` | Mendeteksi ketersediaan aplikasi Resonance pada perangkat. |
| `android.permission.INTERNET` | Komunikasi lokal IPC/HTTP dengan inference engine on-device (`localhost`). |

---

## 4. Cara Build & Instalasi APK via ADB

### Kompilasi Debug APK:
```powershell
# Sesuaikan dengan JDK 25 & Android SDK pada workstation
$env:JAVA_HOME = "C:\Program Files\Java\jdk-25.0.5.0.3"
$env:ANDROID_HOME = "D:\IDE\Sdk"
cd "D:\File Mata Kuliah\Projek\orbiter"
.\gradlew.bat assembleDebug
```
*(Target bytecode Android tetap `JavaVersion.VERSION_21` pada `app/build.gradle.kts` untuk kompatibilitas `minSdk 26` / Android 13.)*

### Instalasi ke HP:
```bash
adb -s 1027525362003387 install -r app/build/outputs/apk/debug/app-debug.apk
```

### Otomasi Pemberian Izin via ADB (Tanpa Perlu Buka Pengaturan Manual):
```bash
# 1. Berikan izin Overlay
adb -s 1027525362003387 shell appops set com.skripsi.orbiter SYSTEM_ALERT_WINDOW allow

# 2. Berikan izin Aksesibilitas
adb -s 1027525362003387 shell settings put secure enabled_accessibility_services com.skripsi.orbiter/com.skripsi.orbiter.service.OrbiterAccessibilityService
adb -s 1027525362003387 shell settings put secure accessibility_enabled 1

# 3. Jalankan Orbiter
adb -s 1027525362003387 shell am start -n com.skripsi.orbiter/.MainActivity
```

