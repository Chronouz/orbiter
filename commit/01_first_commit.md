feat(orbiter): initialize on-device Android SLM agent with SAT Pruning and SSE telemetry

Inisialisasi repositori privat aplikasi agen otonom Android 13 Orbiter untuk eksekusi 100% on-device pada MediaTek Helio G99 dengan runtime native llama-server dan algoritma pemangkasan Semantic Accessibility Tree (SAT) Pruning.

Komponen Utama:
- Aksesibilitas & Pemangkasan (`service/` & `pruner/`):
  - `OrbiterAccessibilityService.kt`: pembacaan hierarki `AccessibilityNodeInfo`, normalisasi pencocokan target, serta injeksi gestur sentuh dan guliran fisik.
  - `SatPruner.kt`: implementasi simetris `traverse()` (`SAT_PRUNED` O(|V|+|E|)), `traverseRaw()` (`RAW_UNPRUNED`), filter view ID generik, dan serialisasi ringkas `toCompactJson()`.
- Orkestrasi Agen & Inferensi Lokal (`agent/`, `client/`, `engine/`):
  - `LlamaServerManager.kt`: resolusi berkas multi-kuantisasi GGUF (`resolveModelFile`), pemilihan `mmap` vs `mmap+mlock`, dan peluncuran `libllama-server.so` (`-c 4096 -np 1 -t 2 --no-cache-prompt --cache-ram 0 --metrics`).
  - `LocalSlmClient.kt`: klien HTTP *Server-Sent Events* (`stream=true`, baca 300s) mengekstrak `TTFT`, `TPOT`, `TPS`, `cache_n`, serta status galat eksplisit tanpa fallback buatan.
  - `OrbiterAgentEngine.kt`: siklus ReAct dengan penulisan log terstruktur `METRICS_JSON` & `/sdcard/Orbiter/logs/orbiter_telemetry.jsonl`.
- Antarmuka & Otomasi (`ui/`, `receiver/`, `resolver/`, Gradle):
  - `FloatingBubbleService.kt`, `OrbiterCommandReceiver.kt`, `DynamicAppResolver.kt`, `DynamicNodeResolver.kt`, `ActionParser.kt`, `OrbiterSafetyGuard.kt`, dan konfigurasi Gradle SDK 31-36 / Java 21.

Catatan Build:
- Native library `arm64-v8a/*.so` (`libllama-common.so` dst.) serta `*.gguf` di-ignore agar repo tetap ringan; tempatkan pustaka ARM64 pada `app/src/main/jniLibs/arm64-v8a/` sebelum menjalankan `.\gradlew.bat assembleDebug`.
