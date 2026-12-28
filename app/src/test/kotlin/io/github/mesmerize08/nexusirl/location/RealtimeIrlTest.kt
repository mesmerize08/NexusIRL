package io.github.mesmerize08.nexusirl.location

import io.github.mesmerize08.nexusirl.core.codable.SwiftJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RealtimeIrlTest {
    private val client = OkHttpClient()

    @Test
    fun pushesJsonToDefaultAndCustomBaseUrlsAndStops() {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(200))
            server.enqueue(MockResponse().setResponseCode(200))
            val base = server.url("/moblin-location/api/token123/cam1/").toString()
            val publisher = assertNotNull(RealtimeIrl.create(base, "1", client))
            assertEquals("", publisher.status())

            publisher.update(latitude = 35.1234, longitude = 138.5678, speed = 2.5, altitude = 120.0, timestampSeconds = 1_700_000_000.5)
            assertEquals(" (1)", publisher.status())
            val push = assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
            assertEquals("POST", push.method)
            assertEquals("/moblin-location/api/token123/cam1/push?key=1", push.path)
            assertTrue(push.getHeader("Content-Type")?.startsWith("application/json") == true, push.getHeader("Content-Type"))
            val body = SwiftJson.decodeFromString(JsonObject.serializer(), push.body.readUtf8())
            assertEquals(35.1234, body.getValue("latitude").jsonPrimitive.double, 1e-6)
            assertEquals(138.5678, body.getValue("longitude").jsonPrimitive.double, 1e-6)
            assertEquals(2.5, body.getValue("speed").jsonPrimitive.double, 1e-6)
            assertEquals(120.0, body.getValue("altitude").jsonPrimitive.double, 1e-6)
            assertEquals(1_700_000_000.5, body.getValue("timestamp").jsonPrimitive.double, 1e-3)

            publisher.stop()
            assertEquals("", publisher.status())
            val stop = assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
            assertEquals("POST", stop.method)
            assertEquals("/moblin-location/api/token123/cam1/stop?key=1", stop.path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun encodesPushKeyAndNormalizesNonFiniteOptionalFields() {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(200))
            val base = server.url("/api").toString()
            val publisher = assertNotNull(RealtimeIrl.create(base, "a b+c", client))
            publisher.update(
                latitude = 35.0,
                longitude = 139.0,
                speed = Double.NaN,
                altitude = Double.POSITIVE_INFINITY,
                timestampSeconds = Double.NaN,
            )
            val push = assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
            assertEquals("/api/push?key=a+b%2Bc", push.path)
            val body = SwiftJson.decodeFromString(JsonObject.serializer(), push.body.readUtf8())
            assertEquals(-1.0, body.getValue("speed").jsonPrimitive.double, 1e-6)
            assertEquals(0.0, body.getValue("altitude").jsonPrimitive.double, 1e-6)
            assertEquals(0.0, body.getValue("timestamp").jsonPrimitive.double, 1e-6)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun rejectsNonFiniteCoordinatesAndInvalidUrlsOrKeys() {
        val server = MockWebServer()
        server.start()
        try {
            val publisher = assertNotNull(RealtimeIrl.create(server.url("/api").toString(), "k", client))
            publisher.update(Double.NaN, 139.0, 0.0, 0.0, 0.0)
            publisher.update(35.0, Double.POSITIVE_INFINITY, 0.0, 0.0, 0.0)
            assertEquals("", publisher.status())
            assertEquals(0, server.requestCount)
        } finally {
            server.shutdown()
        }
        assertNull(RealtimeIrl.create("", "k", client))
        assertNull(RealtimeIrl.create("https://rtirl.com/api", "", client))
        assertNull(RealtimeIrl.create("ws://rtirl.com/api", "k", client))
        assertNull(RealtimeIrl.create("javascript:alert(1)", "k", client))
        assertFalse(isValidRealtimeIrlBaseUrl("ftp://example.com/api"))
        assertTrue(isValidRealtimeIrlBaseUrl("https://rtirl.com/api"))
    }

    @Test
    fun publishesOnlyWhenLiveAndOutsidePrivacyRegions() {
        assertTrue(shouldPublishRealtimeIrl(isLive = true, inPrivacyRegion = false))
        assertFalse(shouldPublishRealtimeIrl(isLive = false, inPrivacyRegion = false))
        assertFalse(shouldPublishRealtimeIrl(isLive = true, inPrivacyRegion = true))
        assertFalse(shouldPublishRealtimeIrl(isLive = false, inPrivacyRegion = true))
    }
}
