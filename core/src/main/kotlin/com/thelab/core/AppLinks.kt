package com.thelab.core

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri

private const val OPEN = "com.thelab.OPEN"

/**
 * Opens the app at [link], such as `the-lab:food`, from outside its own screens. The feature turns it into a screen in
 * [LabFeature.screenAt]. Whatever was open stays underneath.
 */
fun openAppAt(context: Context, link: String): PendingIntent =
    PendingIntent.getActivity(context, 0, intentFor(context, link), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

/** What [openAppAt] sends. Shortcuts need it as it is. */
internal fun intentFor(context: Context, link: String): Intent = Intent(OPEN, Uri.parse(link))
    .setPackage(context.packageName)
    .setComponent(context.packageManager.getLaunchIntentForPackage(context.packageName)?.component)
    // Reuses the open app instead of starting a second one on top of it.
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

/** The link this was opened with. `null` when opened from the list of recent apps, which repeats the last intent. */
val Intent.link: String?
    get() = dataString.takeIf { action == OPEN && flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0 }
