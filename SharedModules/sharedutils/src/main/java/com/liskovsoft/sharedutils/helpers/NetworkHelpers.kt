package com.liskovsoft.sharedutils.helpers

import com.liskovsoft.sharedutils.mylogger.Log
import com.liskovsoft.sharedutils.okhttp.DohProviders
import info.guardianproject.netcipher.NetCipher
import java.net.HttpURLConnection
import java.net.URL
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection

object NetworkHelpers {
    @JvmStatic
    fun getHttpsURLConnection(url: URL): HttpURLConnection {
        // Original value
        //val conn = url.openConnection() as HttpURLConnection
        val conn = getBestHttpsURLConnection(url)

        // Imitate 'keepAlive' = false (cause buffering?)
        // https://stackoverflow.com/questions/3352424/httpurlconnection-openconnection-fails-second-time/3943820#3943820
        //conn.setRequestProperty("connection", "close")

        return conn
    }

    /**
     * Doesn't work with ip (HTTP/1.1 400 Bad Request)
     *
     * Server rejects connection by ip
     */
    @JvmStatic
    fun getDohURLConnection(url: URL): HttpURLConnection {
        return DohProviders.cachedGoogle?.let {
            val ipAddress = it.lookup(url.host)

            val fullUrl = "${url.protocol}://${ipAddress[0].hostName}${url.path}?${url.query}"
            Log.d("NetworkHelpers", fullUrl)

            val conn = getBestHttpsURLConnection(URL(fullUrl))
            // Se conecta por IP: el certificado se verifica contra el host original (url.host), no se acepta todo
            val expectedHost = url.host
            conn.hostnameVerifier = HostnameVerifier { _, session ->
                HttpsURLConnection.getDefaultHostnameVerifier().verify(expectedHost, session)
            }
            conn
        } ?: getBestHttpsURLConnection(url)
    }

    private fun getBestHttpsURLConnection(url: URL): HttpsURLConnection = NetCipher.getCompatibleHttpsURLConnection(url)
}