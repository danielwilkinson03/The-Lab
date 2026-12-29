package com.thelab.food.photo

import android.Manifest
import android.content.ActivityNotFoundException
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.result.contract.ActivityResultContracts.TakePicture
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import com.thelab.core.FeaturePart
import com.thelab.core.Navigator
import com.thelab.core.isShown
import com.thelab.core.ui.KEEP_OUT_OF_TRAINING
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.inFull
import com.thelab.core.ui.shareWithApp
import com.thelab.food.hasCamera
import com.thelab.food.log.LogTime
import com.thelab.food.log.Slot
import com.thelab.food.log.SlotPicker
import com.thelab.food.log.at
import com.thelab.food.log.rememberNow
import com.thelab.food.log.watch
import com.thelab.food.targets.TARGETS_PART
import com.thelab.food.targets.label
import com.thelab.food.today.DayFood
import com.thelab.food.today.dayFood
import com.thelab.food.today.left
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import java.io.IOException
import java.time.format.DateTimeFormatter
import java.util.Locale

val PHOTO_PART = FeaturePart("food.photo", "Meal from a photo", "Shares a photo you choose with Claude, which estimates the meal")

/** Shares a photo of a meal with Claude, for logging into [slot]. */
@Serializable
data class PhotoMeal(val slot: Slot = Slot()) : NavKey

/** Hands a photo of a meal and what is left of the day to Claude. */
@Composable
internal fun PhotoMealScreen(key: PhotoMeal, navigator: Navigator) {
    var slot by rememberSaveable(stateSaver = Slot.Saver) { mutableStateOf(key.slot) }
    val time = slot.at(rememberNow())
    val targetsShown = isShown(TARGETS_PART)
    val (read, failed) = watch("photo-${time.day}", { dayFood(time.day) })
    val day = read?.let { if (targetsShown) it else it.copy(targets = null, type = null) }
    SharePhotoScreen(MEAL_WORDS, photoText(time, day).takeIf { read != null || failed }, navigator) { SlotPicker(slot, isSaved = true) { slot = it } }
}

/**
 * What differs between sharing a photo of a meal and one of a menu.
 *
 * @property next and [hint] show once it is shared.
 * @property longest side of the picture that gets shared, in pixels.
 */
internal class PhotoWords(val title: String, val steps: List<String>, val note: String, val next: String, val hint: String, val longest: Int = MealPhotos.LONGEST_SIDE)

private val MEAL_WORDS = PhotoWords(
    title = "Log from a photo",
    steps = listOf(
        "1. Take or choose a photo of your meal.",
        "2. Share it with Claude, which estimates the calories and macros.",
        "3. Approve the estimate under Claude's suggestions on Today. Nothing is logged before that.",
    ),
    note = "Claude can only add to your log once it is connected in Settings. Until then it answers with the numbers, and you can type them in with Quick add.",
    next = "Send it in Claude. Its estimate then shows up under Claude's suggestions on Today.",
    hint = "If only the photo arrived, tell Claude to log it in The Lab.",
)

/**
 * Takes or picks a photo and shares it with [text]. Nothing is logged here: what Claude makes of it comes back as a
 * suggestion that the owner approves.
 *
 * @param text `null` until its numbers are read.
 * @param choices shown between the photo and the text.
 */
@Composable
internal fun SharePhotoScreen(words: PhotoWords, text: String?, navigator: Navigator, choices: @Composable () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Saved, because Android may stop the app while the camera is open.
    var taking by rememberSaveable { mutableStateOf<String?>(null) }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    var problem by rememberSaveable { mutableStateOf<String?>(null) }
    var isShared by rememberSaveable { mutableStateOf(false) }
    var isBusy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { MealPhotos.deleteOld(context) } }

    /** Makes the copy to share. [original] is the camera's own file, which isn't needed after that. */
    fun use(photo: Uri, original: File? = null) {
        isBusy = true
        problem = null
        scope.launch {
            try {
                chosen = MealPhotos.prepare(context, photo, words.longest).path
                isShared = false
            } catch (_: IOException) {
                problem = "That photo can't be opened. Try another one."
            } finally {
                original?.delete()
                isBusy = false
            }
        }
    }

    val camera = rememberLauncherForActivityResult(TakePicture()) { isTaken ->
        val file = taking?.let(::File)
        taking = null
        if (isTaken && file != null) use(MealPhotos.uriOf(context, file), file) else file?.delete()
    }
    val gallery = rememberLauncherForActivityResult(PickVisualMedia()) { if (it != null) use(it) }
    fun openCamera() {
        problem = null
        val file = MealPhotos.newFile(context)
        taking = file.path
        try {
            camera.launch(MealPhotos.uriOf(context, file))
        } catch (_: ActivityNotFoundException) {
            taking = null
            problem = "No camera app was found. Choose a photo instead."
        }
    }
    val permission = rememberLauncherForActivityResult(RequestPermission()) { isGranted ->
        if (isGranted) openCamera()
        else problem = "The Lab may not use the camera. Choose a photo instead, or allow the camera in your phone's settings, under Apps, The Lab, Permissions."
    }

    val photo by produceState<ImageBitmap?>(null, chosen) {
        value = null
        val path = chosen ?: return@produceState
        value = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(path) }?.asImageBitmap()
        // It was deleted meanwhile, because it was old.
        if (value == null) chosen = null
    }

    LabScreen(
        title = words.title,
        onBack = navigator::back,
        bottom = {
            problem?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LabSecondaryButton("Choose a photo", { gallery.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }, Modifier.weight(1f), !isBusy)
                val take = { if (context.hasCamera()) openCamera() else permission.launch(Manifest.permission.CAMERA) }
                if (chosen == null) LabButton("Take a photo", take, Modifier.weight(1f), !isBusy)
                else LabSecondaryButton("Take another", take, Modifier.weight(1f), !isBusy)
            }
            if (chosen != null) {
                LabButton(
                    if (isShared) "Share again" else "Share with Claude",
                    onClick = {
                        context.shareWithApp(text!!, MealPhotos.uriOf(context, File(chosen!!)))
                        isShared = true
                    },
                    // Not before the numbers are there, because the page promises to show everything that gets shared.
                    enabled = !isBusy && photo != null && text != null,
                )
            }
        },
    ) {
        if (chosen == null) {
            LabCard(title = "How it works", icon = LabIcons.info) {
                words.steps.forEach { Text(it) }
            }
            LabHint(words.note)
        } else {
            if (isShared) {
                LabCard(title = "Next") {
                    Text(words.next)
                    LabHint(words.hint)
                }
            }
            photo?.let {
                Image(it, "Your photo", Modifier.fillMaxWidth().heightIn(max = 320.dp).clip(MaterialTheme.shapes.medium), contentScale = ContentScale.Crop)
            }
            choices()
            LabCard(title = "Goes along with the photo") { Text(text.orEmpty(), style = MaterialTheme.typography.bodyMedium) }
            LabHint("This is everything that gets shared. Where the photo was taken is removed from it. $KEEP_OUT_OF_TRAINING")
        }
    }
}

/** What Claude gets with the photo: what to do with it, when it was eaten, and what is left of that [day] as the Today screen shows it. */
internal fun photoText(time: LogTime, day: DayFood?): String {
    return listOfNotNull(
        "I ate this. Estimate the portion, calories, protein, carbs, fat and fiber. If something you can't see could change the calories a lot, such as oil or a filling, ask me one short question first.",
        "Then suggest it as one food entry, marked as an estimate, with the connector of The Lab, the app I track my food in, so that I can approve it there. " +
            "If you don't have that connector, write the numbers out for me instead.",
        "",
        *whenAndLeft("Eaten", time, day).toTypedArray(),
    ).joinToString("\n")
}

/** When a meal is, and what is left of its [day] without it, as the Today screen shows it. */
internal fun whenAndLeft(verb: String, time: LogTime, day: DayFood?): List<String> {
    val lines = day?.left().orEmpty().filter { it.number != null }
    val type = day?.type?.let { " (${it.label})" }.orEmpty()
    return listOfNotNull(
        "$verb: ${time.at.toLocalDate().inFull()} at ${time.at.format(CLOCK)}",
        "Count it toward the day before, ${time.day.inFull()}.".takeIf { time.day != time.at.toLocalDate() },
    ) + if (lines.isEmpty()) emptyList() else listOf("", "That day$type, without this meal:") + lines.map { "${it.label}: ${it.text}" }
}

private val CLOCK = DateTimeFormatter.ofPattern("h:mm a '(UTC'xxx')'", Locale.US)
