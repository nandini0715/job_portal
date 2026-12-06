package com.graduate.jobportal

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class ApiException(val status: Int, message: String) : Exception(message)

/** Calls execute on MainActivity's worker, never the UI thread. */
class Api {
    @Volatile var baseUrl = "http://10.0.2.2:5001/api"
    @Volatile var token = ""

    fun request(path: String, method: String = "GET", data: JSONObject? = null, pdf: ByteArray? = null): JSONObject {
        val bytes = exchange(path, method, data, pdf)
        return JSONObject(String(bytes, Charsets.UTF_8))
    }

    fun download(path: String): ByteArray = exchange(path, "GET", null, null)

    private fun exchange(path: String, method: String, data: JSONObject?, pdf: ByteArray?): ByteArray {
        val connection = URL(baseUrl.trimEnd('/') + path).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 15000
            connection.readTimeout = 20000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "application/json")
            if (token.isNotEmpty()) connection.setRequestProperty("Authorization", "Bearer $token")
            if (pdf != null) {
                val boundary = "GraduateLaunchBoundary"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                connection.outputStream.use {
                    it.write("--$boundary\r\nContent-Disposition: form-data; name=\"resume\"; filename=\"resume.pdf\"\r\nContent-Type: application/pdf\r\n\r\n".toByteArray())
                    it.write(pdf)
                    it.write("\r\n--$boundary--\r\n".toByteArray())
                }
            } else if (data != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(data.toString().toByteArray(Charsets.UTF_8)) }
            }
            val status = connection.responseCode
            val response = (if (status in 200..299) connection.inputStream else connection.errorStream)?.use { it.readBytes() } ?: byteArrayOf()
            if (status !in 200..299) {
                val message = runCatching { JSONObject(String(response)).getString("error") }.getOrDefault("Server returned $status.")
                throw ApiException(status, message)
            }
            return response
        } finally { connection.disconnect() }
    }
}
