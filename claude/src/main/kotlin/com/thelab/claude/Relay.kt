package com.thelab.claude

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URISyntaxException

/** Talks to the owner's relay. docs/SYNC_FORMAT.md lists the requests, and all of them are safe to repeat. */
fun interface Relay {
    /**
     * Sends one request, with [key] if there is one. Throws [RelayRefused] when the relay says no, and any
     * other [IOException] when no usable answer came back.
     */
    suspend fun call(method: String, path: String, body: JsonObject?, key: String?): JsonObject
}

/** The relay's own "no". [code] is one of its short error codes. */
class RelayRefused(val status: Int, val code: String) : IOException("The relay refused: $status $code")

class HttpRelay(private val address: String) : Relay {
    override suspend fun call(method: String, path: String, body: JsonObject?, key: String?): JsonObject = withContext(Dispatchers.IO) {
        val request = URI("$address/sync/v1/$path").toURL().openConnection() as HttpURLConnection
        try {
            request.requestMethod = method
            request.connectTimeout = 15_000
            request.readTimeout = 30_000
            request.useCaches = false
            // Otherwise a redirect could carry the key and the data to another address.
            request.instanceFollowRedirects = false
            request.setRequestProperty("Accept", "application/json")
            if (key != null) request.setRequestProperty("Authorization", "Bearer $key")
            if (body != null) {
                // Not setFixedLengthStreamingMode: with it, Java hides a 401 answer to a request that had a body.
                val bytes = body.toString().toByteArray()
                request.doOutput = true
                request.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                request.outputStream.use { it.write(bytes) }
            }
            val status = request.responseCode
            val text = (if (status < 400) request.inputStream else request.errorStream)
                ?.use { String(it.readNBytes(MAX_ANSWER_BYTES)) }.orEmpty()
            if (status == 200) return@withContext parse(text, JsonObject.serializer())
            // A page from hotel wifi or from Cloudflare itself says nothing about whether this phone is connected.
            throw RelayRefused(status, parse(text, Refusal.serializer()).error)
        } finally {
            request.disconnect()
        }
    }

    private fun <T> parse(text: String, type: KSerializer<T>): T = try {
        AnswerJson.decodeFromString(type, text)
    } catch (e: SerializationException) {
        throw IOException("That answer isn't from the relay", e)
    }

    @Serializable
    private data class Refusal(val error: String)

    private companion object {
        const val MAX_ANSWER_BYTES = 4 * 1024 * 1024
    }
}

internal val AnswerJson = Json { ignoreUnknownKeys = true }

/**
 * Turns what the owner typed or pasted into the relay's address, or `null` if it can't be one. Only
 * encrypted connections are possible.
 */
fun relayAddress(typed: String): String? {
    val text = typed.trim()
    val uri = try {
        URI(if ("://" in text) text else "https://$text")
    } catch (_: URISyntaxException) {
        return null
    }
    val host = uri.host?.lowercase() ?: return null
    if (!uri.scheme.equals("https", ignoreCase = true) || uri.userInfo != null || '.' !in host) return null
    return "https://$host" + if (uri.port == -1) "" else ":${uri.port}"
}
