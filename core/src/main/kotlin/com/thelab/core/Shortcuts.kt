package com.thelab.core

import android.content.Context
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Icon
import androidx.annotation.DrawableRes

/**
 * Something the owner can do right from the app's icon, by holding it. It can also be dragged out onto the Home Screen.
 *
 * @property id starts with the feature's id and never changes once released, or one on the Home Screen stops working.
 * @property icon plain, like a tab's. [publishShortcuts] adds the colors.
 * @property link opened with [LabFeature.screenAt].
 * @property part offers it only while this part is shown.
 */
data class AppShortcut(val id: String, val label: String, @DrawableRes val icon: Int, val link: String, val part: FeaturePart? = null)

/**
 * Tells Android what holding the app's icon offers.
 *
 * @param usable the ones whose feature isn't hidden. Those already on the Home Screen work, and any of [all] that
 *   aren't usable turn gray there.
 * @param offered the ones to show when the icon is held, first one first.
 */
fun publishShortcuts(context: Context, all: List<AppShortcut>, usable: List<AppShortcut>, offered: List<AppShortcut>) {
    val manager = context.getSystemService(ShortcutManager::class.java) ?: return
    val hidden = all - usable.toSet()
    manager.disableShortcuts(hidden.map { it.id }, "This is turned off in The Lab's Settings.")
    manager.enableShortcuts(usable.map { it.id })
    val infos = usable.associateWith { shortcut ->
        ShortcutInfo.Builder(context, shortcut.id)
            .setShortLabel(shortcut.label)
            .setIcon(shortcutIcon(context, shortcut.icon))
            .setIntent(intentFor(context, shortcut.link))
            .setRank(offered.indexOf(shortcut).coerceAtLeast(0))
            .build()
    }
    // Also gives the ones on the Home Screen the newest look.
    manager.updateShortcuts(infos.values.toList())
    manager.dynamicShortcuts = offered.map(infos::getValue)
}

/** Draws [icon] in the widgets' colors. This is the only place that decides how shortcuts look. */
private fun shortcutIcon(context: Context, @DrawableRes icon: Int): Icon {
    // Android's sizes for an icon whose outer part the launcher cuts to its own shape.
    val density = context.resources.displayMetrics.density
    val size = (108 * density).toInt()
    val edge = (36 * density).toInt()
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.drawColor(context.getColor(R.color.widget_primary))
    context.getDrawable(icon)!!.mutate().run {
        setTint(context.getColor(R.color.widget_on_primary))
        setBounds(edge, edge, size - edge, size - edge)
        draw(canvas)
    }
    return Icon.createWithAdaptiveBitmap(bitmap)
}
