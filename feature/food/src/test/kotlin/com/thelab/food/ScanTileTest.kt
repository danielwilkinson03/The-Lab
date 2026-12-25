package com.thelab.food

import android.app.Application
import android.service.quicksettings.Tile
import com.thelab.core.FeatureVisibility
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** The Scan button in Quick Settings. */
@RunWith(RobolectricTestRunner::class)
class ScanTileTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val tile = Robolectric.setupService(ScanTile::class.java)

    @Test
    fun opensTheScannerForLoggingNow() {
        tile.onStartListening()
        assertEquals(Tile.STATE_INACTIVE, tile.qsTile.state)
        val screen = FoodFeature.screenAt(SCAN_LINK) as ScanBarcode
        assertEquals(ScanBarcode(), screen.copy(opened = 0))
        assertTrue(screen.opened > 0)
    }

    @Test
    fun isGrayAndDoesNothingWhileScanningIsHidden() {
        val visibility = FeatureVisibility.load(app)
        for (hidden in listOf(BarcodeScan.id, FoodFeature.id)) {
            visibility.setShown(hidden, false)
            tile.onStartListening()
            assertEquals(Tile.STATE_UNAVAILABLE, tile.qsTile.state)
            tile.onClick()
            assertNull(shadowOf(app).nextStartedActivity)
            visibility.setShown(hidden, true)
        }
    }
}
