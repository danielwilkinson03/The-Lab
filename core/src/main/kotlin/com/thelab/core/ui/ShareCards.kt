package com.thelab.core.ui

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.thelab.core.FeaturePart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID

/** One switch for every way in. It belongs to no tab, so Settings lists it by itself. */
val SHARE_CARDS_PART = FeaturePart("share.cards", "Cards to send to friends", "Turns a workout, a record or a card of your year into a picture. Nothing leaves the phone until you send it")

/** Says the same on every button that opens a [ShareCardScreen]. */
const val SEND_TO_FRIENDS = "Send to friends"

/**
 * What a picture says. Friends read it, so "you" is never the owner, and nothing private goes on it without being asked
 * for: no notes, no body weight on a card about something else.
 *
 * @property big the number or name it is about. @property unit what [big] counts, or belongs to.
 * @property extras what the owner can leave off.
 * @property period such as "2030", next to the name of the app.
 */
data class ShareCard(val title: String, val big: String, val unit: String?, val extras: List<ShareExtra> = emptyList(), val period: String? = null)

/** @property label names its chip. Remembered by that, so the next card starts the same. */
data class ShareExtra(val label: String, val lines: List<String> = emptyList(), val rows: List<Pair<String, String>> = emptyList())

/**
 * One thing to make a picture of.
 *
 * @property withoutWeights says the same without any weight. `null` only when [card] has none in it.
 */
data class ShareSubject(val id: String, val label: String, val card: ShareCard, val withoutWeights: ShareCard? = null)

/** Such as "2.7%". `null` when it is too little to show, or there is nothing to compare with. */
fun percentUp(from: Long, to: Long): String? {
    if (from <= 0 || to <= from) return null
    val percent = BigDecimal(to - from).multiply(BigDecimal(100)).divide(BigDecimal(from), 1, RoundingMode.HALF_UP)
    return if (percent.signum() == 0) null else "${percent.stripTrailingZeros().toPlainString()}%"
}

private enum class Look(val label: String) { BLACK("Black"), CHALK("Chalk"), SEE_THROUGH("See-through") }

/** How the last card looked, for the next one. Not in backups. */
private class ShareChoices(context: Context) {
    private val saved = context.applicationContext.getSharedPreferences("share_cards", Context.MODE_PRIVATE)
    private var lookNow by mutableStateOf(Look.entries.firstOrNull { it.name == saved.getString("look", null) } ?: Look.BLACK)
    private var hideNow by mutableStateOf(saved.getBoolean("hide_weights", false))
    private var offNow by mutableStateOf(saved.getStringSet("off", null).orEmpty().toSet())

    var look: Look
        get() = lookNow
        set(value) {
            lookNow = value
            saved.edit().putString("look", value.name).apply()
        }
    var hideWeights: Boolean
        get() = hideNow
        set(value) {
            hideNow = value
            saved.edit().putBoolean("hide_weights", value).apply()
        }

    fun isOn(extra: String) = extra !in offNow

    fun setOn(extra: String, on: Boolean) {
        offNow = if (on) offNow - extra else offNow + extra
        saved.edit().putStringSet("off", offNow).apply()
    }
}

/**
 * Shows the picture as it will be sent, with what can be on it. Only "Send" makes the file, and then Android's share
 * sheet asks who gets it.
 *
 * @param subjects `null` while they are read, and empty when what they were about is gone.
 * @param start the id of the subject to start with.
 */
@Composable
fun ShareCardScreen(subjects: List<ShareSubject>?, start: String?, onBack: () -> Unit, unreadable: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val choices = remember(context) { ShareChoices(context) }
    val layer = rememberGraphicsLayer()
    var picked by rememberSaveable { mutableStateOf(start) }
    var photoAt by rememberSaveable { mutableStateOf<Uri?>(null) }
    var photo by remember { mutableStateOf<ImageBitmap?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(PickVisualMedia()) { if (it != null) photoAt = it }
    LaunchedEffect(photoAt) {
        problem = null
        // Until the new one is there, so that the old one can't be sent in its place.
        photo = null
        photo = try {
            photoAt?.let { context.readPhoto(it, LONGEST_SIDE).asImageBitmap() }
        } catch (_: IOException) {
            problem = "That photo can't be read. Pick another one, or take it off."
            null
        }
    }

    val subject = subjects?.run { firstOrNull { it.id == picked } ?: firstOrNull() }
    val behind = photo.takeIf { choices.look == Look.SEE_THROUGH }

    fun send() {
        if (sending) return
        sending = true
        problem = null
        scope.launch {
            try {
                val picture = layer.toImageBitmap().asAndroidBitmap()
                val file = ShareCards.save(context, picture, isPhoto = behind != null)
                context.shareWithApp(null, ShareCards.uriOf(context, file), if (behind != null) "image/jpeg" else "image/png")
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                problem = "The picture couldn't be saved. Is the phone full?"
            } finally {
                sending = false
            }
        }
    }

    LabScreen(
        title = SEND_TO_FRIENDS,
        onBack = onBack,
        bottom = {
            problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            // A photo that is still being read must not be missing from what is sent.
            if (subject != null) LabButton("Send", { send() }, enabled = !sending && (photoAt == null || photo != null || choices.look != Look.SEE_THROUGH), icon = LabIcons.share)
        },
    ) {
        if (unreadable) LabUnreadable()
        if (subjects == null) return@LabScreen
        if (subject == null) return@LabScreen LabHint("There is nothing left to show. It was changed or deleted.")
        if (subjects.size > 1) LabChips(subjects, listOf(subject), { it.label }, { picked = it.id }, inOneRow = true)
        val card = subject.withoutWeights?.takeIf { choices.hideWeights } ?: subject.card
        // Above the picture, whose height changes with them, so that none moves away from under a finger.
        LabChoice(Look.entries, choices.look, { it.label }, { choices.look = it })
        if (subject.withoutWeights != null || card.extras.isNotEmpty()) {
            LabHint("What's on it")
            val switches = listOfNotNull(WEIGHTS.takeIf { subject.withoutWeights != null }) + card.extras.map { it.label }
            LabChips(switches, switches.filter { if (it == WEIGHTS) !choices.hideWeights else choices.isOn(it) }, { it }, { label ->
                if (label == WEIGHTS) choices.hideWeights = !choices.hideWeights else choices.setOn(label, !choices.isOn(label))
            })
        }
        Picture(card.copy(extras = card.extras.filter { choices.isOn(it.label) }), choices.look, behind, layer)
        if (choices.look == Look.SEE_THROUGH) {
            LabSecondaryButton(if (photoAt == null) "Put it on a photo" else "Pick another photo", { pick.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }, icon = LabIcons.camera)
            if (photoAt != null) LabSecondaryButton("Take the photo off", { photoAt = null }, icon = LabIcons.undo)
            else LabHint("Without a photo, the squares behind it stay empty. Some chat apps fill them with a color.")
        }
        LabHint("Nothing leaves the phone until you tap Send and pick who gets it.")
    }
}

private const val WEIGHTS = "Weights"

/** The picture is this wide in its own measure, so it looks the same on every phone and with every text size. */
private const val WIDTH = 360f

/** A long side in dots for a photo behind a card. More than a chat app keeps. */
private const val LONGEST_SIDE = 2048

@Composable
private fun Picture(card: ShareCard, look: Look, photo: ImageBitmap?, layer: GraphicsLayer) = BoxWithConstraints(Modifier.fillMaxWidth().border(1.dp, LabTheme.paper.line)) {
    val density = Density(constraints.maxWidth / WIDTH, fontScale = 1f)
    val seeThrough = look == Look.SEE_THROUGH
    LabTheme(dark = look != Look.CHALK) {
        val colors = MaterialTheme.colorScheme
        CompositionLocalProvider(LocalDensity provides density, LocalContentColor provides colors.onBackground) {
            // What is drawn before the layer is only on this page: squares for what is see-through.
            val shape = Modifier.fillMaxWidth().then(if (seeThrough && photo == null) Modifier.squares() else Modifier).drawWithContent {
                layer.record { this@drawWithContent.drawContent() }
                drawLayer(layer)
            }
            when {
                photo != null -> {
                    // Upright or square at the widest, so that the card has room.
                    val aspect = (photo.width.toFloat() / photo.height).coerceIn(9f / 16, 1f)
                    Box(shape.heightIn(min = (WIDTH / aspect).dp), Alignment.BottomStart) {
                        Image(photo, contentDescription = "Your photo", Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                        Words(card, Modifier.background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f)))), SHADOW)
                    }
                }
                seeThrough -> Words(card, shape, SHADOW)
                else -> Words(card, shape.background(colors.background).graphLines(LabTheme.paper.grid).heightIn(min = (WIDTH * 1.2f).dp))
            }
        }
    }
}

/** Keeps chalk readable on a bright photo or chat. */
private val SHADOW = Shadow(Color.Black.copy(alpha = 0.8f), Offset(0f, 2f), blurRadius = 8f)

private fun Modifier.squares() = clipToBounds().drawBehind {
    val side = 12.dp.toPx()
    drawRect(Color(0xFF6B6B6B))
    for (x in 0..(size.width / side).toInt()) for (y in 0..(size.height / side).toInt()) {
        if ((x + y) % 2 == 0) drawRect(Color(0xFF7A7A7A), Offset(x * side, y * side), Size(side, side))
    }
}

/** More exercises than this would make the picture too long to read in a chat. */
private const val MOST_ROWS = 8

@Composable
private fun Words(card: ShareCard, modifier: Modifier, shadow: Shadow? = null) {
    val type = MaterialTheme.typography
    val hue = LabTheme.hue

    @Composable
    fun Words(text: String, style: TextStyle, modifier: Modifier = Modifier, maxLines: Int = 2) =
        Text(text, modifier, style = style.copy(shadow = shadow), maxLines = maxLines, overflow = TextOverflow.Ellipsis)

    // The name of the app stays at the bottom, however little there is above it.
    Column(modifier.fillMaxWidth().padding(24.dp), Arrangement.SpaceBetween) {
        Words(card.title, type.headlineSmall, Modifier.fillMaxWidth().underlined(hue))
        Column(Modifier.padding(vertical = 24.dp), Arrangement.spacedBy(16.dp)) {
            Column {
                Words(card.big, if (card.big.length <= 11) type.displayLarge else type.displaySmall, maxLines = 3)
                card.unit?.let { Words(it, type.headlineSmall) }
            }
            for (extra in card.extras) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (line in extra.lines) Words(line, type.bodyLarge, maxLines = 3)
                    for ((name, value) in extra.rows.take(MOST_ROWS)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Words(name, type.bodyLarge, Modifier.weight(1f).alignByBaseline(), maxLines = 1)
                            Words(value, type.titleMedium, Modifier.alignByBaseline(), maxLines = 1)
                        }
                    }
                    val more = extra.rows.size - MOST_ROWS
                    if (more > 0) Words("and $more more", type.bodyLarge)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Words("The Lab", type.titleLarge, Modifier.weight(1f))
            card.period?.let { Words(it, type.titleLarge) }
        }
    }
}

/** Lends out single files of [ShareCards]. A class of its own, so that another provider can't clash with it. */
class ShareCardProvider : FileProvider()

/** Pictures on their way to a friend. They sit in the app's cache, which is never backed up, and are gone about an hour later. */
object ShareCards {
    private const val KEEP_MS = 60 * 60 * 1000L
    private const val JPEG_QUALITY = 92

    private fun folder(context: Context) = File(context.cacheDir, "share-cards").apply { mkdirs() }

    internal fun uriOf(context: Context, file: File): Uri = FileProvider.getUriForFile(context, "${context.packageName}.share-cards", file)

    /** @throws IOException when there is no room for it. */
    internal suspend fun save(context: Context, picture: Bitmap, isPhoto: Boolean): File = withContext(Dispatchers.IO) {
        deleteOld(context)
        val file = File(folder(context), "${UUID.randomUUID()}.${if (isPhoto) "jpg" else "png"}")
        val done = file.outputStream().use { picture.compress(if (isPhoto) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG, JPEG_QUALITY, it) }
        if (!done) throw IOException("The picture wasn't written")
        file
    }

    /** Not right after sending, because the other app may still be reading. */
    fun deleteOld(context: Context, now: Long = System.currentTimeMillis()) {
        folder(context).listFiles().orEmpty().filter { now - it.lastModified() > KEEP_MS }.forEach { it.delete() }
    }
}
