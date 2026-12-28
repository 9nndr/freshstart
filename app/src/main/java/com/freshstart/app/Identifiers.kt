package com.freshstart.app

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.telephony.TelephonyManager
import java.net.NetworkInterface

object Identifiers {

    data class Item(val label: String, val value: String, val locked: Boolean = false)

    fun all(context: Context): List<Item> = listOf(
        Item("Android ID", androidId(context)),
        Item("معرّف Google (GSF)", gsfId(context)),
        Item("بصمة البناء", Build.FINGERPRINT),
        Item("الجهاز", "${Build.MANUFACTURER} ${Build.MODEL}"),
        Item("السيريال", serial(), true),
        Item("IMEI", imei(context), true),
        Item("MAC الواي فاي", wifiMac(context)),
        Item("IP محلي", localIp()),
        Item("اسم الجهاز", deviceName(context)),
    )

    private fun androidId(context: Context): String =
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "—"

    private fun gsfId(context: Context): String = try {
        val uri = Uri.parse("content://com.google.android.gsf.gservices")
        context.contentResolver.query(uri, null, null, arrayOf("android_id"), null)?.use { c ->
            if (c.moveToFirst() && c.columnCount >= 2) {
                val raw = c.getString(1)
                if (raw != null && raw.isNotEmpty()) java.lang.Long.toHexString(raw.toLong()) else "—"
            } else "—"
        } ?: "—"
    } catch (_: Throwable) {
        "غير متاح"
    }

    private fun serial(): String = try {
        Build.getSerial()
    } catch (_: Throwable) {
        "يحتاج روت"
    }

    private fun imei(context: Context): String = try {
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
        tm.imei ?: "غير متاح"
    } catch (_: Throwable) {
        "يحتاج روت"
    }

    private fun wifiMac(context: Context): String = try {
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager
        @Suppress("DEPRECATION")
        val mac = wm.connectionInfo?.macAddress ?: "—"
        if (mac == "02:00:00:00:00:00") "معشّى" else mac
    } catch (_: Throwable) {
        "—"
    }

    private fun localIp(): String = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .asSequence()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList().asSequence() }
            .firstOrNull { !it.isLoopbackAddress && it is java.net.Inet4Address }
            ?.hostAddress ?: "—"
    } catch (_: Throwable) {
        "—"
    }

    private fun deviceName(context: Context): String =
        Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME) ?: "—"
}
