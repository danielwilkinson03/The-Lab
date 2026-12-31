package com.thelab.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabSecondaryButton

/** The newest official release. Test versions are never behind this address. */
internal const val NEWEST_RELEASE = "https://github.com/danielwilkinson03/The-Lab/releases/latest"
internal const val NEWEST_APP = "$NEWEST_RELEASE/download/the-lab.apk"

/** Says which version this is, and gets a newer one. The app only opens the phone's browser: it contacts nobody itself. */
@Composable
internal fun UpdatesCard() {
    val context = LocalContext.current
    var noBrowser by remember { mutableStateOf(false) }
    LabCard(title = "Updates", icon = LabIcons.bringIn) {
        LabHint("You have version ${BuildConfig.VERSION_NAME}. See if there's a newer one, download it, open the file and tap Update. Everything you logged stays.")
        LabHint("Never uninstall the app to update it: that deletes what you logged.")
        LabSecondaryButton("See the newest version", onClick = { noBrowser = !context.openInBrowser(NEWEST_RELEASE) }, icon = LabIcons.show)
        LabSecondaryButton("Download it", onClick = { noBrowser = !context.openInBrowser(NEWEST_APP) }, icon = LabIcons.bringIn)
        if (noBrowser) LabHint("This phone has no browser to open it with. The address is $NEWEST_RELEASE")
    }
}

private fun Context.openInBrowser(address: String): Boolean = try {
    startActivity(Intent(Intent.ACTION_VIEW, address.toUri()))
    true
} catch (_: ActivityNotFoundException) {
    false
}
