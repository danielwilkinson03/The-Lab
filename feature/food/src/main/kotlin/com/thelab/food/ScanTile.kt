package com.thelab.food

import android.app.StatusBarManager
import android.content.ComponentName
import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.thelab.core.FeatureVisibility
import com.thelab.core.openAppAt
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabSecondaryButton

/**
 * The Scan button in Quick Settings, the panel that opens by swiping down from the top of the phone.
 * Never rename or move this class: Android would remove the button from the owner's panel.
 */
class ScanTile : TileService() {
    private fun isUsable() = FeatureVisibility.load(this).run { isShown(FoodFeature.id) && isShown(BarcodeScan.id) }

    override fun onStartListening() {
        val tile = qsTile ?: return
        val usable = isUsable()
        // It has nothing to switch on, so it always looks "off", and gray while scanning is hidden.
        tile.state = if (usable) Tile.STATE_INACTIVE else Tile.STATE_UNAVAILABLE
        tile.subtitle = if (usable) null else getString(R.string.scan_tile_hidden)
        tile.updateTile()
    }

    override fun onClick() {
        if (!isUsable()) return
        val open = Runnable { startActivityAndCollapse(openAppAt(this, SCAN_LINK)) }
        // The food log stays behind the phone's lock.
        if (isLocked) unlockAndRun(open) else open.run()
    }
}

/** For Settings: adds [ScanTile] without having to edit the panel by hand. */
@Composable
fun ScanTileCard() {
    val context = LocalContext.current
    val name = stringResource(R.string.scan_tile_name)
    var answer by remember { mutableStateOf<String?>(null) }
    LabCard(title = "Scan button in Quick Settings", icon = LabIcons.scan) {
        LabHint("Swipe down from the top of your phone and tap it to scan a barcode, from any app.")
        LabSecondaryButton("Add the Scan button", onClick = {
            context.getSystemService(StatusBarManager::class.java).requestAddTileService(
                ComponentName(context, ScanTile::class.java),
                name,
                Icon.createWithResource(context, R.drawable.ic_scan),
                context.mainExecutor,
            ) { result ->
                answer = when (result) {
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "Added."
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "It's already there."
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> null
                    else -> "That didn't work. You can add it by hand: swipe down twice from the top, tap the pencil, and look for Scan food."
                }
            }
        }, modifier = Modifier.padding(top = 8.dp), icon = LabIcons.add)
        answer?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
    }
}
