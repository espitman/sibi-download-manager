package com.espitman.sdm.data

import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.json.JSONObject

/** Personalize the shipped extension only with the listener's own address, never session data. */
internal object CompanionPackage {
    fun forListener(template: ByteArray, address: Inet4Address, port: Int): ByteArray {
        val configuration = JSONObject().put("address", "http://${address.hostAddress}:$port")
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { output ->
            ZipInputStream(template.inputStream()).use { input ->
                while (true) {
                    val entry = input.nextEntry ?: break
                    if (entry.name == "phone.json") continue
                    output.putNextEntry(ZipEntry(entry.name))
                    input.copyTo(output)
                    output.closeEntry()
                }
            }
            output.putNextEntry(ZipEntry("phone.json"))
            output.write(configuration.toString().toByteArray())
            output.closeEntry()
        }
        return bytes.toByteArray()
    }
}
