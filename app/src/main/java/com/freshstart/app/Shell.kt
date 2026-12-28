package com.freshstart.app

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku
import java.util.concurrent.TimeUnit

object Shell {

    private const val DEFAULT_TIMEOUT = 60_000L
    private val validName = Regex("^[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+$")

    fun binderAlive(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun ready(): Boolean = binderAlive() && runCatching {
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    /** يشغّل أمر بصلاحية adb. يرجع (نجح، المخرجات). استدعِه خارج الـ main thread. */
    fun sh(command: String, timeoutMs: Long = DEFAULT_TIMEOUT): Pair<Boolean, String> {
        return try {
        val method = Shizuku::class.java.getDeclaredMethod(
            "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java
        ).apply { isAccessible = true }
        val process = method.invoke(null, arrayOf("sh", "-c", "$command 2>&1"), null, null) as Process
        val sb = StringBuilder()
        val reader = Thread {
            runCatching {
                process.inputStream.bufferedReader().use { r -> r.forEachLine { sb.appendLine(it) } }
            }
        }
        reader.start()
        val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        if (!finished) {
            runCatching { process.destroy() }
            reader.join(600)
            false to (sb.toString().trim() + "\n[انتهت المدة]")
        } else {
            reader.join(1500)
            val code = runCatching { process.exitValue() }.getOrDefault(-1)
            (code == 0) to sb.toString().trim()
        }
        } catch (e: Exception) {
            false to (e.message ?: e.toString())
        }
    }

    data class Options(
        val leftovers: Boolean = true,
        val permissions: Boolean = true,
        val reinstall: Boolean = false,
    )

    fun reset(pkg: String, options: Options): String {
        if (!validName.matches(pkg)) return "اسم حزمة غير صالح"
        sh("am force-stop $pkg", 20_000)

        if (options.reinstall) {
            val (_, pathOut) = sh("pm path $pkg", 30_000)
            val apks = pathOut.lines()
                .map { it.trim() }
                .filter { it.startsWith("package:") }
                .map { it.removePrefix("package:").trim() }
                .filter { it.isNotEmpty() }
            if (apks.size != 1) return "التطبيق مقسّم لأكتر من APK — إعادة التثبيت مش مدعومة"
            val apk = apks.first()
            val dir = "/sdcard/Download/freshstart"
            val dest = "$dir/$pkg.apk"
            sh("mkdir -p $dir", 15_000)
            val (copied, copyOut) = sh("cp \"$apk\" \"$dest\"", 60_000)
            if (!copied) return "فشل نسخ الـ APK: $copyOut"
            val (removed, removeOut) = sh("pm uninstall $pkg", 120_000)
            if (!removed) return "فشل الحذف: $removeOut"
            val (installed, installOut) = sh("pm install -r \"$dest\"", 180_000)
            return if (installed) "اتعاد تثبيته نظيف" else "اتشال وماتثبتش: $installOut — الـ APK في $dest"
        }

        val (cleared, clearOut) = sh("pm clear --user 0 $pkg")
        if (!cleared || !clearOut.contains("Success")) return "فشل المسح: $clearOut"

        var leftoversNote = ""
        if (options.leftovers) {
            val (removed, err) = sh(
                "rm -rf /sdcard/Android/data/$pkg /sdcard/Android/media/$pkg /sdcard/Android/obb/$pkg",
                60_000
            )
            if (!removed) leftoversNote = " · فشل حذف البقايا: $err"
        }

        var perms = 0
        if (options.permissions) perms = revokeAll(pkg)

        return buildString {
            append("تم المسح")
            if (options.leftovers) append(" + البقايا")
            if (options.permissions) append(" + $perms إذن")
            append(leftoversNote)
        }
    }

    private fun revokeAll(pkg: String): Int {
        val (_, dump) = sh("dumpsys package $pkg", 40_000)
        val perms = dump.lines()
            .map { it.trim() }
            .filter { it.startsWith("android.permission.") && it.contains(": granted=true") }
            .map { it.substringBefore(":").trim() }
            .distinct()
        perms.forEach { sh("pm revoke $pkg $it", 15_000) }
        sh("cmd appops reset $pkg", 15_000)
        return perms.size
    }

    fun newIp(): String {
        val before = Net.publicIp()
        val (enabled, enableOut) = sh("cmd connectivity airplane-mode enable", 20_000)
        if (!enabled) return "فشل: $enableOut"
        Thread.sleep(4_000)
        val (disabled, disableOut) = sh("cmd connectivity airplane-mode disable", 20_000)
        if (!disabled) return "اقفل وضع الطيران يدويًا: $disableOut"
        var after: String? = null
        for (i in 0 until 20) {
            Thread.sleep(1_500)
            after = Net.publicIp()
            if (after != null) break
        }
        return when {
            after == null -> "الشبكة ما رجعتش — اتأكد من الاتصال"
            before == null -> "الـ IP الحالي: $after"
            after == before -> "الـ IP زي ما هو ($after) — على الواي فاي محتاج VPN"
            else -> "اتغير: $before ← $after"
        }
    }

    fun privateDnsState(): String {
        val (_, mode) = sh("settings get global private_dns_mode", 15_000)
        val (_, host) = sh("settings get global private_dns_specifier", 15_000)
        return when (mode.trim()) {
            "hostname" -> "مخصص: ${host.trim().ifEmpty { "—" }}"
            "opportunistic" -> "تلقائي"
            "off" -> "مقفول"
            else -> "—"
        }
    }

    fun setPrivateDns(mode: String, host: String = ""): String = when (mode) {
        "off" -> report(sh("settings put global private_dns_mode off", 15_000), "DNS الخاص مقفول")
        "auto" -> report(sh("settings put global private_dns_mode opportunistic", 15_000), "DNS الخاص تلقائي")
        else -> {
            if (!host.matches(Regex("^[A-Za-z0-9.-]{3,80}$"))) "اسم السيرفر غير صالح"
            else {
                sh("settings put global private_dns_specifier $host", 15_000)
                report(sh("settings put global private_dns_mode hostname", 15_000), "DNS الخاص: $host")
            }
        }
    }

    fun setDeviceName(name: String): String {
        if (!name.matches(Regex("^[\\p{L}\\p{N} ._-]{1,32}$"))) return "اسم غير صالح"
        return report(sh("settings put global device_name \"$name\"", 15_000), "اتغير اسم الجهاز")
    }

    private fun report(result: Pair<Boolean, String>, okText: String): String {
        val (ok, out) = result
        return if (ok) okText else "فشل: $out"
    }
}
