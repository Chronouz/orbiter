# Panduan Folder `commit/` — Repositori Orbiter (Private)

Folder ini menyimpan draf pesan commit Markdown untuk repositori **private** Android `orbiter` dengan identitas author lokal **`Chronouz`** (`09021282328068@student.unsri.ac.id`).

## Aturan Penamaan Berkas
- Format: `NN_<topik_singkat>.md` (urutan numerik dua digit, huruf kecil, garis bawah), contoh:
  - `01_first_commit.md` — commit perdana aplikasi Android *Orbiter*, modul `SatPruner`, klien SSE, dan manajer `llama-server`.
  - `02_template_commit.md` — templat commit lanjutan (salin menjadi `03_<topik>.md`, dst.).

## Standar Format Pesan (*Conventional Commits*)
- **Baris 1 (Header)**: `<type>(<scope>): <ringkasan singkat imperatif <= 72 karakter>`
  - `type`: `feat` | `fix` | `docs` | `perf` | `refactor` | `test` | `chore`
- **Baris 2**: Kosong.
- **Baris 3+ (Body)**: Poin terstruktur perubahan modul Kotlin/Gradle beserta status kompilasi/pengujian di perangkat fisik.

## Cara Menggunakan
```powershell
git add .
git status
git commit -F commit/01_first_commit.md
```

> **Catatan Push & Native Binaries**: Biner `.so` di `app/src/main/jniLibs/` (`>260 MB`, `libllama-common.so` `85 MB`), `.gradle/`, `build/`, `local.properties`, dan `*.apk` di-ignore oleh `.gitignore`. Sebelum `git push` ke akun `Chronouz`, pastikan remote diset `--private` dan sesi `gh auth` aktif di `Chronouz`.
