package com.skripsi.orbiter.resolver

import android.util.Log
import com.skripsi.orbiter.model.ActionCommand
import com.skripsi.orbiter.service.OrbiterAccessibilityService
import kotlinx.coroutines.delay

class DynamicNodeResolver(
    private val appResolver: DynamicAppResolver
) {

    private val tag = "DynamicNodeResolver"

    suspend fun resolveAndExecute(
        command: ActionCommand,
        a11yService: OrbiterAccessibilityService?,
        setOverlayVisible: (Boolean) -> Unit,
        onProgress: (String) -> Unit
    ): Pair<Boolean, String> {
        val actionType = command.action.lowercase().trim()
        val target = command.elementId ?: command.targetPackage ?: ""

        Log.i(tag, "Executing action '$actionType' on target '$target'")

        return when (actionType) {
            "open_app" -> {
                onProgress("Mencari aplikasi '$target' via DynamicAppResolver...")
                var pkg = appResolver.resolvePackage(target)
                if (pkg == null && !command.thought.isNullOrBlank()) {
                    pkg = appResolver.resolvePackage(command.thought)
                }
                if (pkg != null) {
                    onProgress("Meluncurkan aplikasi $pkg...")
                    val launched = appResolver.launchApp(pkg)
                    if (launched) {
                        delay(1600) // Wait for target app to render and establish a11y window
                        Pair(true, "Berhasil membuka aplikasi $pkg")
                    } else {
                        Pair(false, "Gagal meluncurkan intent aplikasi $pkg")
                    }
                } else {
                    Pair(false, "Aplikasi '$target' tidak ditemukan pada perangkat")
                }
            }

            "click", "tap" -> {
                if (a11yService == null) {
                    return Pair(false, "Aksesibilitas belum aktif")
                }

                onProgress("Mempersiapkan klik elemen...")
                setOverlayVisible(false)
                delay(150)

                var executed = false
                if (command.coordinates != null && command.coordinates.size >= 2) {
                    val cx = command.coordinates[0].toFloat()
                    val cy = command.coordinates[1].toFloat()
                    onProgress("Menjalankan tap pada koordinat ($cx, $cy)...")
                    a11yService.executeClickAt(cx, cy) { success ->
                        executed = success
                    }
                } else if (target.isNotEmpty()) {
                    onProgress("Mencari elemen '$target' di layar aktif...")
                    executed = a11yService.findAndClick(target)
                }

                delay(300) // Allow animation to settle
                setOverlayVisible(true)

                if (executed) {
                    Pair(true, "Berhasil mengeksekusi klik pada $target")
                } else {
                    Pair(false, "Gagal menemukan atau mengklik elemen $target")
                }
            }

            "scroll" -> {
                if (a11yService == null) return Pair(false, "Aksesibilitas belum aktif")

                val dir = command.direction ?: "down"
                onProgress("Mengeksekusi scrolling ke arah $dir...")
                setOverlayVisible(false)
                delay(150)

                a11yService.executeScroll(dir)
                delay(450)
                setOverlayVisible(true)

                Pair(true, "Berhasil melakukan scroll $dir pada layar")
            }

            "input", "type" -> {
                if (a11yService == null) return Pair(false, "Aksesibilitas belum aktif")
                val textToInput = command.text ?: target
                onProgress("Menginput teks '$textToInput'...")

                setOverlayVisible(false)
                delay(150)

                // 1. Try direct text injection into editable field (EditText)
                var inputOk = if (target.isNotEmpty() && target != "keypad") {
                    a11yService.executeInputText(target, textToInput)
                } else {
                    false
                }

                // 2. Fallback for Keypads / Calculators: sequential button tapping
                if (!inputOk) {
                    onProgress("Mengetik urutan karakter '$textToInput' pada tombol layar...")
                    var allCharsTapped = true
                    for (ch in textToInput) {
                        if (ch.isWhitespace()) continue
                        val chStr = ch.toString()
                        var tapped = a11yService.findAndClick(chStr)
                        if (!tapped) {
                            // Try common operator aliases for calculators
                            val alias = when (ch) {
                                '+' -> "plus"
                                '-' -> "minus"
                                '*' -> "mul"
                                '/' -> "div"
                                '=' -> "equal"
                                else -> chStr
                            }
                            tapped = a11yService.findAndClick(alias)
                        }
                        if (!tapped) {
                            // Try button resource ID suffix (e.g. btn_1, digit_1, btn1, digit1)
                            tapped = a11yService.findAndClick("btn_$ch") ||
                                     a11yService.findAndClick("digit_$ch") ||
                                     a11yService.findAndClick("digit$ch") ||
                                     a11yService.findAndClick("btn$ch")
                        }
                        if (tapped) {
                            allCharsTapped = true
                        }
                        delay(220) // Natural tap delay for UI event queue
                    }
                    inputOk = allCharsTapped
                }

                delay(300)
                setOverlayVisible(true)

                if (inputOk) {
                    Pair(true, "Berhasil menginputkan '$textToInput'")
                } else {
                    Pair(false, "Gagal menginput teks pada elemen target")
                }
            }

            "back" -> {
                if (a11yService == null) return Pair(false, "Aksesibilitas belum aktif")
                onProgress("Mengeksekusi navigasi kembali...")
                val ok = a11yService.performBack()
                delay(400)
                Pair(ok, "Navigasi kembali dieksekusi")
            }

            "home" -> {
                if (a11yService == null) return Pair(false, "Aksesibilitas belum aktif")
                onProgress("Mengeksekusi tombol Beranda...")
                val ok = a11yService.performHome()
                delay(500)
                Pair(ok, "Kembali ke Beranda")
            }

            else -> {
                delay(300)
                Pair(true, "Aksi $actionType selesai diproses")
            }
        }
    }
}
