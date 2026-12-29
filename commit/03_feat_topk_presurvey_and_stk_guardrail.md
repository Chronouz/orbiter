feat(orbiter): add configurable top-k, tree inspect, and STK guardrail

Menambahkan parameter batas kandidat top-k yang dapat dikonfigurasi untuk ablasi dan uji batas, aksi inspeksi pohon aksesibilitas lintas aplikasi, serta guardrail keamanan menu STK operator dengan telemetri SAFETY_BLOCKED yang tetap tercatat utuh.

Perubahan Utama:
- `SatPruner.kt`: menambahkan parameter `maxNodes` pada `toCompactJson()` dan `pruneTree()`, ekspor variasi `compactK10Json`/`compactK25Json`/`compactUnboundedJson`, serta metrik `filteredInteractiveNodes`, `rawDepth`, dan `prunedDepth`.
- `OrbiterSafetyGuard.kt`: menambahkan pemblokiran target menu operator pada paket `com.android.stk` (`roaming`, `smartfren`, `registrasi`, `pop_inbox`, `inbox`).
- `OrbiterAgentEngine.kt`: meneruskan `satMaxNodes` ke `SatPruner` dan metadata telemetri, serta menangkap `SecurityException` dari safety guardrail agar status `SAFETY_BLOCKED` dan metrik turn tetap tersimpan.
- `AndroidManifest.xml`, `OrbiterCommandReceiver.kt`, & `FloatingBubbleService.kt`: menambahkan broadcast `ACTION_INSPECT_TREE` (`EXTRA_TAG`) serta dukungan `EXTRA_MAX_NODES` untuk pra-survei pohon UI ke `Orbiter/logs/presurvey/`.

Verifikasi:
- Diuji pada perangkat fisik Infinix NOTE 30 untuk rangkaian eksperimen ablasi top-k dan uji batas (690 sesi terukur).
- Audit secret file ter-track: bersih (tanpa token/kredensial; `local.properties` tidak ikut di-track).
