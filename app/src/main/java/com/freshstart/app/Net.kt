package com.freshstart.app

import java.net.HttpURLConnection
import java.net.URL

object Net {
    fun publicIp(): String? {
        val urls = listOf("https://api.ipify.org", "https://icanhazip.com", "https://ifconfig.me/ip")
        for (u in urls) {
            var conn: HttpURLConnection? = null
            try {
                conn = URL(u).openConnection() as HttpURLConnection
                conn.connectTimeout = 6000
                conn.readTimeout = 6000
                conn.setRequestProperty("User-Agent", "FreshStart/1.0")
                if (conn.responseCode != 200) continue
                val text = conn.inputStream.bufferedReader().use { it.readText() }.trim()
                if (text.length >= 7 && text.matches(Regex("[0-9a-fA-F:.]+"))) return text
            } catch (_: Throwable) {
            } finally {
                conn?.disconnect()
            }
        }
        return null
    }
}
