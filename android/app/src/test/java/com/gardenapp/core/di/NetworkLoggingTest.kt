package com.gardenapp.core.di

import com.gardenapp.BuildConfig
import com.gardenapp.core.network.ServerConfig
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.logging.Handler
import java.util.logging.LogRecord
import java.util.logging.Logger

class NetworkLoggingTest {

    private val server = MockWebServer()
    private val originalBaseUrl = ServerConfig.baseUrl
    private val logger = Logger.getLogger(OkHttpClient::class.java.name)
    private val lines = mutableListOf<String>()
    private val handler = object : Handler() {
        override fun publish(record: LogRecord) { lines += record.message }
        override fun flush() = Unit
        override fun close() = Unit
    }

    @Before
    fun setUp() {
        server.start()
        ServerConfig.baseUrl = server.url("/").toString().trimEnd('/')
        logger.addHandler(handler)
    }

    @After
    fun tearDown() {
        logger.removeHandler(handler)
        ServerConfig.baseUrl = originalBaseUrl
        server.shutdown()
    }

    /** Posts through the app's real client and returns everything it logged. */
    private fun logOf(path: String, sent: String, received: String): String {
        server.enqueue(MockResponse().setBody(received))
        val request = Request.Builder().url(server.url(path)).post(sent.toRequestBody()).build()
        NetworkModule.provideOkHttpClient().newCall(request).execute().use { it.body!!.string() }
        return lines.joinToString("\n")
    }

    @Test
    fun `login never logs the password or token`() {
        val log = logOf("/api/auth/login", """{"password":"hunter2"}""", """{"token":"secret-token"}""")
        assertFalse(log, log.contains("hunter2"))
        assertFalse(log, log.contains("secret-token"))
    }

    @Test
    fun `other bodies are logged in debug builds only`() {
        val log = logOf("/api/tasks", """{"title":"Water"}""", """{"id":1}""")
        assertEquals(BuildConfig.DEBUG, log.contains("Water"))
        assertTrue(BuildConfig.DEBUG || log.isEmpty())
    }
}
