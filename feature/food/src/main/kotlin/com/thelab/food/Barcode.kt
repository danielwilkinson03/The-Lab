package com.thelab.food

/*
 * Package barcodes, always handled as 13 digits: UPC-A and EAN-8 get zeros in front, and UPC-E, the short
 * form on small packages, is written out in full. That keeps two products from ever sharing a number.
 */

/** What the scanner read. It writes UPC-A and UPC-E out as 13 digits itself. */
internal fun scannedBarcode(text: String): String? =
    text.takeIf { it.length == 8 || it.length == 13 }?.padStart(13, '0')?.takeIf(::checkDigitFits)

/**
 * What a number typed from a package can mean, likeliest first. Empty when it has a typo or a digit missing.
 *
 * A few numbers of 8 digits are both a UPC-E and an EAN-8, which only the bars tell apart. UPC-E goes first,
 * because it is far more common on US packages.
 */
internal fun typedBarcode(text: String): List<String> = when (text.length) {
    8 -> listOfNotNull(upcEInFull(text), text.padStart(13, '0'))
    12, 13 -> listOf(text.padStart(13, '0'))
    else -> emptyList()
}.filter(::checkDigitFits)

/**
 * True for the label a store prints on meat, cheese or deli food it weighs itself. Its number holds the weight
 * or the price, so it differs on every package and can't lead back to a food.
 */
internal fun isStoreLabel(barcode: String) = barcode.startsWith("02")

/** The last digit is worked out from the others, which catches nearly every misread and typo. */
private fun checkDigitFits(barcode: String): Boolean =
    barcode.all { it in '0'..'9' } &&
        barcode.reversed().withIndex().sumOf { (index, digit) -> digit.digitToInt() * if (index % 2 == 0) 1 else 3 } % 10 == 0

private fun upcEInFull(short: String): String? {
    if (short.first() !in "01") return null
    val digits = short.substring(1, 7)
    val body = when (val last = digits.last()) {
        '0', '1', '2' -> digits.take(2) + last + "0000" + digits.substring(2, 5)
        '3' -> digits.take(3) + "00000" + digits.substring(3, 5)
        '4' -> digits.take(4) + "00000" + digits[4]
        else -> digits.take(5) + "0000" + last
    }
    return "0" + short.first() + body + short.last()
}

/**
 * Decides when a barcode in front of the camera counts as scanned.
 *
 * It has to be read twice, because a wrong read would log the wrong food. The one scanned last is then ignored
 * until it has been out of sight, or going back to the scanner would open the same food again at once.
 */
internal class ScanFilter(private var scannedLast: String?) {
    private var candidate: String? = null
    private var lastSeen: Long? = null
    private var isReleased = scannedLast == null

    sealed interface Result {
        data object Nothing : Result
        data object SameAsBefore : Result
        data class Scanned(val barcode: String) : Result
    }

    /** Call for every camera picture, with `null` when it shows no barcode. */
    fun see(barcode: String?, atMillis: Long): Result {
        if (!isReleased) {
            val since = lastSeen ?: atMillis.also { lastSeen = it }
            if (atMillis - since >= OUT_OF_SIGHT_MILLIS) {
                isReleased = true
            } else if (barcode == scannedLast) {
                lastSeen = atMillis
                return Result.SameAsBefore
            }
        }
        if (barcode == null) return Result.Nothing
        if (barcode == candidate) {
            scannedLast = barcode
            lastSeen = atMillis
            isReleased = false
            candidate = null
            return Result.Scanned(barcode)
        }
        candidate = barcode
        return Result.Nothing
    }

    private companion object {
        const val OUT_OF_SIGHT_MILLIS = 1500
    }
}
