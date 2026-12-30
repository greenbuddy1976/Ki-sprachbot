package com.example.ai

import android.util.Log
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap

/**
 * Keeps adult websites away while the app is locked. The "safe" switch of the web search does not
 * remove them, so every website is checked with the family filter of Cloudflare.
 * As a [Dns] it also stops redirects to a blocked website.
 */
class TeenFilter(private val client: OkHttpClient) : Dns {
    private val checked = ConcurrentHashMap<String, Boolean>()

    /** Websites that cannot be checked count as not allowed. */
    fun isAllowed(host: String): Boolean {
        if (isOnBlockList(host)) return false
        checked[host]?.let { return it }
        return try {
            val url = "https://family.cloudflare-dns.com/dns-query".toHttpUrl().newBuilder()
                .addQueryParameter("name", host).addQueryParameter("type", "A").build()
            val request = Request.Builder().url(url).header("Accept", "application/dns-json").build()
            client.newCall(request).execute().use { response ->
                response.isSuccessful && isAllowedAnswer(JSONObject(response.body?.string().orEmpty()))
            }.also { checked[host] = it }
        } catch (e: Exception) {
            Log.w("TeenFilter", "Could not check a website", e)
            false
        }
    }

    override fun lookup(hostname: String): List<InetAddress> =
        if (isAllowed(hostname)) Dns.SYSTEM.lookup(hostname) else throw UnknownHostException("Blocked: $hostname")

    companion object {
        // Mixed websites that the family filter lets through although much there is for adults.
        private val blockList =
            listOf("reddit.com", "x.com", "twitter.com", "patreon.com", "tumblr.com", "onlyfans.com", "4chan.org")

        fun isOnBlockList(host: String): Boolean =
            blockList.any { host.equals(it, ignoreCase = true) || host.endsWith(".$it", ignoreCase = true) }

        /** The filter answers with the address 0.0.0.0 for blocked websites. */
        fun isAllowedAnswer(answer: JSONObject): Boolean {
            val records = answer.optJSONArray("Answer") ?: return false
            val addresses = (0 until records.length()).map(records::getJSONObject)
                .filter { it.optInt("type") == 1 }.map { it.optString("data") }
            return addresses.isNotEmpty() && "0.0.0.0" !in addresses
        }
    }
}
