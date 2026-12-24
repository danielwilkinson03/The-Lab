package com.thelab.food

import com.thelab.food.ScanFilter.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BarcodeTest {
    @Test
    fun everyFormBecomes13Digits() {
        assertEquals("0036000291452", typedBarcode("036000291452").first())
        assertEquals("4006381333931", typedBarcode("4006381333931").first())
        assertEquals("0000096385074", typedBarcode("96385074").first())
        assertEquals("0000096385074", scannedBarcode("96385074"))
        assertEquals("0036000291452", scannedBarcode("0036000291452"))
    }

    /** One for each way UPC-E shortens a number. */
    @Test
    fun shortUpcIsWrittenOutInFull() {
        assertEquals("0042100005264", typedBarcode("04252614").first())
        assertEquals("0012000003455", typedBarcode("01234505").first())
        assertEquals("0012300000451", typedBarcode("01234531").first())
        assertEquals("0012340000053", typedBarcode("01234543").first())
        assertEquals("0012345000065", typedBarcode("01234565").first())
    }

    @Test
    fun anAmbiguousShortNumberKeepsBothMeanings() =
        assertEquals(listOf("0101214000098", "0000010121498"), typedBarcode("10121498"))

    @Test
    fun typosAndMissingDigitsAreCaught() {
        assertEquals(emptyList<String>(), typedBarcode("036000291453"))
        assertEquals(emptyList<String>(), typedBarcode("03600029145"))
        assertEquals(emptyList<String>(), typedBarcode(""))
        assertNull(scannedBarcode("0036000291453"))
        assertNull(scannedBarcode("https://example.com"))
    }

    @Test
    fun storeLabelsAreRecognized() {
        assertEquals(true, isStoreLabel("0212345678903"))
        assertEquals(false, isStoreLabel("0036000291452"))
        assertEquals(false, isStoreLabel("2012345678900"))
    }

    @Test
    fun aBarcodeCountsWhenReadTwice() {
        val filter = ScanFilter(scannedLast = null)
        assertEquals(Result.Nothing, filter.see("A", 0))
        assertEquals(Result.Nothing, filter.see("B", 30))
        assertEquals(Result.Nothing, filter.see(null, 60))
        assertEquals(Result.Scanned("B"), filter.see("B", 90))
    }

    @Test
    fun theLastOneWaitsUntilItHasBeenOutOfSight() {
        val filter = ScanFilter(scannedLast = "A")
        assertEquals(Result.Nothing, filter.see(null, 0))
        assertEquals(Result.SameAsBefore, filter.see("A", 1000))
        assertEquals(Result.SameAsBefore, filter.see("A", 2400))
        assertEquals(Result.Nothing, filter.see(null, 3000))
        assertEquals(Result.Nothing, filter.see("A", 4000))
        assertEquals(Result.Scanned("A"), filter.see("A", 4030))
    }

    /** Otherwise the phone would buzz with every picture while the package stays in view. */
    @Test
    fun aSecondScanOfTheSameOneAlsoCountsOnce() {
        val filter = ScanFilter(scannedLast = "A")
        filter.see(null, 0)
        filter.see("A", 2000)
        assertEquals(Result.Scanned("A"), filter.see("A", 2030))
        assertEquals(Result.SameAsBefore, filter.see("A", 2060))
        assertEquals(Result.SameAsBefore, filter.see("A", 2090))
    }

    @Test
    fun aDifferentPackageScansRightAway() {
        val filter = ScanFilter(scannedLast = "A")
        assertEquals(Result.SameAsBefore, filter.see("A", 0))
        assertEquals(Result.Nothing, filter.see("B", 30))
        assertEquals(Result.Scanned("B"), filter.see("B", 60))
    }
}
