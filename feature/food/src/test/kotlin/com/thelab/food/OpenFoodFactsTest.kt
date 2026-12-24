package com.thelab.food

import com.thelab.core.data.Nutrients
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
class OpenFoodFactsTest {
    private val barcode = "0036000291452"

    /** Answers one request with [status] and [body], and returns what [ask] returned with every line it had sent. */
    private fun <T> answering(status: Int, body: String, header: String = "X-Test: 1", ask: suspend (OpenFoodFacts) -> T): Pair<T, List<String>> =
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            val sent = mutableListOf<String>()
            val answer = thread {
                server.accept().use { socket ->
                    val lines = socket.getInputStream().bufferedReader()
                    while (true) sent += lines.readLine()?.ifEmpty { null } ?: break
                    socket.getOutputStream().write("HTTP/1.1 $status X\r\nContent-Length: ${body.length}\r\nConnection: close\r\n$header\r\n\r\n$body".toByteArray())
                }
            }
            val result = runBlocking { ask(OpenFoodFacts("http://127.0.0.1:${server.localPort}")) }
            answer.join()
            result to sent
        }

    /** The owner allowed the barcode and nothing else. If this fails, something new is being sent. */
    @Test
    fun onlyTheBarcodeIsSent() {
        val (_, sent) = answering(404, "{}") { it.find(barcode) }
        val fields = "product_name,product_name_en,brands,serving_size,serving_quantity,serving_quantity_unit,product_quantity_unit,nutriments"
        assertEquals("GET /api/v2/product/$barcode.json?fields=$fields HTTP/1.1", sent.first())
        val headers = sent.drop(1).associate { it.substringBefore(':').lowercase() to it.substringAfter(": ") }
        assertEquals("TheLab/1.0", headers["user-agent"])
        assertEquals(emptySet<String>(), headers.keys - setOf("user-agent", "accept", "host", "connection", "cache-control", "pragma", "accept-encoding"))
    }

    @Test
    fun anUnknownBarcodeIsNotAnError() {
        assertNull(answering(404, """{"status":0}""") { it.find(barcode) }.first)
        assertNull(answering(200, """{"status":0}""") { it.find(barcode) }.first)
    }

    @Test
    fun aRedirectIsNotFollowed() {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { elsewhere ->
            elsewhere.soTimeout = 300
            assertThrows(IOException::class.java) { answering(302, "", "Location: http://127.0.0.1:${elsewhere.localPort}/") { it.find(barcode) } }
            assertThrows(SocketTimeoutException::class.java) { elsewhere.accept() }
        }
    }

    @Test
    fun aBusyServerOrAnotherPageCountsAsNoAnswer() {
        assertThrows(IOException::class.java) { answering(503, "") { it.find(barcode) } }
        assertThrows(IOException::class.java) { answering(200, "<html>Hotel wifi</html>") { it.find(barcode) } }
        assertThrows(IOException::class.java) { answering(200, "[]") { it.find(barcode) } }
    }

    /** The label's own serving is used as it is, because working it out from 100 g would round it. */
    @Test
    fun theLabelsServingIsKept() {
        val food = parseProduct(
            """{"product":{"product_name":"Made-up bar","brands":"Sample, Other","serving_size":"1 bar (68 g)","serving_quantity":"68",
            "serving_quantity_unit":"g","nutriments":{"energy-kcal_serving":250,"energy-kcal_100g":367.647,"proteins_serving":10,
            "proteins_100g":14.7,"carbohydrates_serving":"43","fat_serving":6.5}}}""",
            barcode,
        )!!
        assertEquals("Made-up bar", food.name)
        assertEquals("Sample", food.brand)
        assertEquals("36000291452", food.barcode)
        assertEquals("1 bar (68 g)", food.servingName)
        assertEquals(68_000L, food.servingWeightMg)
        assertEquals(Nutrients(250_000, 10_000, 43_000, 6_500, null), food.nutrients)
    }

    @Test
    fun aDrinkIsMeasuredInMilliliters() {
        val food = parseProduct(
            """{"product":{"product_name":"Made-up cola","serving_size":"1 can","serving_quantity":355,"serving_quantity_unit":"ml",
            "nutriments":{"energy-kcal_serving":140}}}""",
            barcode,
        )!!
        assertNull(food.servingWeightMg)
        assertEquals(355_000L, food.servingVolumeUl)
    }

    @Test
    fun aDrinkIsRecognizedByItsServingToo() {
        val food = parseProduct(
            """{"product":{"product_name":"Made-up juice","serving_size":"1 glass (250 ml)","serving_quantity":250,"nutriments":{"energy-kcal_serving":110}}}""",
            barcode,
        )!!
        assertEquals(250_000L, food.servingVolumeUl)
    }

    @Test
    fun everyWayToWriteAVolumeIsADrink() {
        for (size in listOf("33 cl", "0.33 l", "3,3dl", "12 fl oz", "12 FL. OZ (355 mL)", "330ml")) {
            val food = parseProduct("""{"product":{"product_name":"Made-up soda","serving_size":"$size","serving_quantity":330,"nutriments":{"energy-kcal_serving":139}}}""", barcode)!!
            assertEquals(size, 330_000L, food.servingVolumeUl)
        }
        for (size in listOf("30 g", "1 large (50 g)", "2 oz (56 g)")) {
            val food = parseProduct("""{"product":{"product_name":"Made-up snack","serving_size":"$size","serving_quantity":30,"nutriments":{"energy-kcal_serving":139}}}""", barcode)!!
            assertEquals(size, 30_000L, food.servingWeightMg)
        }
    }

    @Test
    fun withoutAServingItIsPer100Grams() {
        val food = parseProduct("""{"product":{"product_name":"Made-up spread","serving_quantity":15,"nutriments":{"energy-kcal_100g":539,"fat_100g":30.9}}}""", barcode)!!
        assertEquals("100 g", food.servingName)
        assertEquals(100_000L, food.servingWeightMg)
        assertEquals(Nutrients(539_000, null, null, 30_900, null), food.nutrients)
    }

    @Test
    fun impossibleNumbersAreLeftEmpty() {
        val food = parseProduct("""{"product":{"product_name":"Made-up","nutriments":{"energy-kcal_100g":-5,"proteins_100g":1600,"fat_100g":"lots","fiber_100g":"1e-999999999","carbohydrates_100g":"1e999999999"}}}""", barcode)!!
        assertEquals(Nutrients.UNKNOWN, food.nutrients)
    }

    @Test
    fun aProductWithNothingFilledInIsUnknown() = assertNull(parseProduct("""{"product":{"nutriments":{}}}""", barcode))
}
