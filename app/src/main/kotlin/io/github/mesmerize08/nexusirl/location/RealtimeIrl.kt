// Port of Moblin/Integrations/RealtimeIrl/RealtimeIrl.swift @15eeacd.
package io.github.mesmerize08.nexusirl.location

import io.github.mesmerize08.nexusirl.core.websocket.ReconnectingWebSocket
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicInteger

/** Returns true only when location updates should be pushed to RealtimeIRL. */
internal fun shouldPublishRealtimeIrl(isLive: Boolean, inPrivacyRegion: Boolean): Boolean = isLive && !inPrivacyRegion

/** Checks whether [baseUrl] is a valid `http://` or `https://` RealtimeIRL base URL. */
internal fun isValidRealtimeIrlBaseUrl(baseUrl: String): Boolean {
    val normalized = baseUrl.trim().trimEnd('/')
    val url = normalized.toHttpUrlOrNull() ?: return false
    return (url.scheme == "http" || url.scheme == "https") && url.host.isNotEmpty()
}

/**
 * Sends live GPS updates to a RealtimeIRL-compatible endpoint (`POST <baseUrl>/push?key=...` and
 * `POST <baseUrl>/stop?key=...`), matching upstream Moblin.
 */
class RealtimeIrl private constructor(private val pushUrl: HttpUrl, private val stopUrl: HttpUrl, private val client: OkHttpClient) {
    private val updateCount = AtomicInteger(0)

    fun status(): String {
        val count = updateCount.get()
        return if (count > 0) " ($count)" else ""
    }

    fun update(latitude: Double, longitude: Double, speed: Double, altitude: Double, timestampSeconds: Double) {
        if (!latitude.isFinite() || !longitude.isFinite()) {
            return
        }
        val safeSpeed = if (speed.isFinite()) speed else -1.0
        val safeAltitude = if (altitude.isFinite()) altitude else 0.0
        val safeTimestamp = if (timestampSeconds.isFinite()) timestampSeconds else 0.0
        updateCount.incrementAndGet()
        val body = buildJsonObject {
            put("latitude", latitude)
            put("longitude", longitude)
            put("speed", safeSpeed)
            put("altitude", safeAltitude)
            put("timestamp", safeTimestamp)
        }.toString().toRequestBody(JSON_MEDIA_TYPE)
        enqueue(Request.Builder().url(pushUrl).post(body).build())
    }

    fun stop() {
        updateCount.set(0)
        enqueue(Request.Builder().url(stopUrl).post(EMPTY_BODY).build())
    }

    private fun enqueue(request: Request) {
        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                // Never log the URL path or push key; transient network errors are expected while moving.
            }

            override fun onResponse(call: Call, response: Response) {
                response.close()
            }
        })
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json".toMediaType()
        private val EMPTY_BODY = ByteArray(0).toRequestBody(null)

        fun create(baseUrl: String, pushKey: String, client: OkHttpClient = ReconnectingWebSocket.SHARED_CLIENT): RealtimeIrl? {
            val normalizedBase = baseUrl.trim().trimEnd('/')
            val trimmedKey = pushKey.trim()
            if (normalizedBase.isEmpty() || trimmedKey.isEmpty()) {
                return null
            }
            if (!isValidRealtimeIrlBaseUrl(normalizedBase)) {
                return null
            }
            val encodedKey = URLEncoder.encode(trimmedKey, "UTF-8")
            val pushUrl = "$normalizedBase/push?key=$encodedKey".toHttpUrlOrNull() ?: return null
            val stopUrl = "$normalizedBase/stop?key=$encodedKey".toHttpUrlOrNull() ?: return null
            return RealtimeIrl(pushUrl, stopUrl, client)
        }
    }
}
