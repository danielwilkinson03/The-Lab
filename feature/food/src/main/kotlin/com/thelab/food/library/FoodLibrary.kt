package com.thelab.food.library

import android.content.Context

/** Every food that can be looked up, all of it stored on the phone. Search and barcode scanning both go through here. */
class FoodLibrary internal constructor(context: Context) {
    /** Best match first. A query that is still being typed works too. */
    suspend fun search(query: String, limit: Int = 50): List<Food> = emptyList()

    /** [barcode] as scanned: UPC-A, UPC-E or EAN, with or without leading zeros. `null` when it is unknown. */
    suspend fun findBarcode(barcode: String): Food? = null

    suspend fun find(id: String): Food? = null

    companion object {
        /** The app's one library. */
        fun of(context: Context): FoodLibrary = FoodLibrary(context)
    }
}
