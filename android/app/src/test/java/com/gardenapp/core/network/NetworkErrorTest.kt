package com.gardenapp.core.network

import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

class NetworkErrorTest {
    private fun message(body: String) =
        HttpException(Response.error<Any>(409, body.toResponseBody())).toNetworkError().message

    @Test
    fun `the server's own message is shown without its JSON wrapper`() {
        assertEquals("Remove it first", message("""{"detail":"Remove it first"}"""))
        assertEquals("Bad gateway", message("Bad gateway"))
    }
}
