package com.thelab.food

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.thelab.core.FeaturePart
import com.thelab.core.Navigator
import com.thelab.core.data.CustomFood
import com.thelab.core.ui.LabButton
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIconButton
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.food.library.Food
import com.thelab.food.library.FoodLibrary
import com.thelab.food.log.Slot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.io.IOException

/** Hides every way into [ScanBarcodeScreen]. */
val BarcodeScan = FeaturePart("food.barcode", "Barcode scanner")

internal const val SCAN_LINK = "the-lab:food/scan"

/**
 * Scans a package, for logging into [slot].
 *
 * @property opened tells one visit from another, as in [AddFood].
 */
@Serializable
data class ScanBarcode(val slot: Slot = Slot(), val opened: Long = 0) : NavKey {
    companion object {
        /** For logging now, from outside the app. */
        fun now() = ScanBarcode(opened = System.currentTimeMillis())
    }
}

internal fun EntryProviderScope<NavKey>.scanScreens(navigator: Navigator) {
    entry<ScanBarcode> { key ->
        val library = FoodLibrary.of(LocalContext.current)
        ScanBarcodeScreen(
            find = library::findBarcode,
            findOnline = OpenFoodFacts()::find,
            onBack = navigator::back,
            onFound = { navigator.open(LogFood(it.id, key.slot)) },
            onUnknown = { barcode, online -> navigator.open(EditFood(barcode = barcode, logInto = key.slot, online = online)) },
        )
    }
}

/** Draws the camera and reports what it sees, like [BarcodeCamera]. Tests swap in a pretend one. */
internal typealias CameraView = @Composable (isLit: Boolean, onSee: (String?) -> Unit, onFail: () -> Unit, modifier: Modifier) -> Unit

/**
 * Finds a food by the barcode on its package, scanned or typed.
 *
 * @param find looks up 13 digits on the phone.
 * @param findOnline looks them up on Open Food Facts when the phone has nothing. Throws [IOException] when it can't be reached.
 * @param onUnknown gets the 13 digits that no food on the phone has, with what was found online, if anything.
 */
@Composable
internal fun ScanBarcodeScreen(
    find: suspend (barcode: String) -> Food?,
    findOnline: suspend (barcode: String) -> CustomFood?,
    onBack: () -> Unit,
    onFound: (Food) -> Unit,
    onUnknown: (barcode: String, online: CustomFood?) -> Unit,
    camera: CameraView = { isLit, onSee, onFail, modifier -> BarcodeCamera(isLit, onSee, onFail, modifier) },
) {
    // Everything a page switch must not lose is kept here, because a page that isn't showing forgets its own.
    val permission = rememberCameraPermission()
    var isTyping by rememberSaveable { mutableStateOf(false) }
    var digits by rememberSaveable { mutableStateOf("") }
    var scannedLast by rememberSaveable { mutableStateOf<String?>(null) }
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    var unreached by rememberSaveable { mutableStateOf<String?>(null) }
    var unopened by rememberSaveable { mutableStateOf<List<String>?>(null) }
    var lookup by remember { mutableStateOf<Job?>(null) }
    val isBusy = lookup != null
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    /** Looks for every one of [barcodes] on the phone, and for the first one online. */
    fun lookUp(barcodes: List<String>) {
        if (lookup != null) return
        message = null
        unreached = null
        unopened = null
        val barcode = barcodes.first()
        lookup = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val food = try {
                    barcodes.firstNotNullOfOrNull { find(it) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    unopened = barcodes
                    return@launch
                }
                if (food == null && isStoreLabel(barcode)) {
                    message = STORE_LABEL
                    return@launch
                }
                val online = if (food == null) findOnline(barcode) else null
                // While this page is closing it is no longer resumed, and nothing may open on top of the next one.
                lifecycle.withResumed {
                    digits = ""
                    if (food != null) onFound(food) else onUnknown(barcode, online)
                }
            } catch (_: IOException) {
                unreached = barcode
            } finally {
                // A cancelled one can take a while to stop, and by then the next may be running.
                if (lookup == coroutineContext.job) lookup = null
            }
        }.also { it.start() }
    }

    val notReached = unreached
    val notOpened = unopened
    if (notReached != null) {
        val close = { unreached = null }
        BackHandler(onBack = close)
        NotReachedPage(notReached, onBack = close, onRetry = { lookUp(listOf(notReached)) }, onAdd = {
            unreached = null
            onUnknown(notReached, null)
        })
    } else if (notOpened != null) {
        val close = { unopened = null }
        BackHandler(onBack = close)
        LabScreen(title = "Scan barcode", onBack = close) { CannotOpen(onRetry = { lookUp(notOpened) }) }
    } else if (isTyping) {
        val backToCamera = {
            lookup?.cancel()
            lookup = null
            isTyping = false
            message = null
        }
        BackHandler(onBack = backToCamera)
        TypeBarcode(
            digits = digits,
            message = message,
            isBusy = isBusy,
            onBack = backToCamera,
            onEdit = {
                digits = it
                message = null
            },
            onDone = ::lookUp,
        )
    } else {
        ScanPage(
            camera = camera,
            permission = permission,
            scannedLast = scannedLast,
            isBusy = isBusy,
            message = message,
            onBack = onBack,
            onType = {
                isTyping = true
                message = null
            },
            onScan = {
                scannedLast = it
                lookUp(listOf(it))
            },
        )
    }
}

@Composable
private fun ScanPage(
    camera: CameraView,
    permission: CameraPermission,
    scannedLast: String?,
    isBusy: Boolean,
    message: String?,
    onBack: () -> Unit,
    onType: () -> Unit,
    onScan: (String) -> Unit,
) {
    var isLit by remember { mutableStateOf(false) }
    var hasFailed by remember { mutableStateOf(false) }
    var isSameAsBefore by remember { mutableStateOf(false) }
    val filter = remember { ScanFilter(scannedLast) }
    val haptics = LocalHapticFeedback.current
    val isCameraOn = permission.isGranted && !hasFailed
    // Android turns the light off when the app leaves the screen.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { isLit = false }

    LabScreen(
        title = "Scan barcode",
        onBack = onBack,
        actions = {
            if (isCameraOn) {
                LabIconButton(
                    icon = if (isLit) R.drawable.ic_flashlight_off else R.drawable.ic_flashlight_on,
                    description = if (isLit) "Turn off the light" else "Turn on the light",
                    onClick = { isLit = !isLit },
                )
            }
        },
        bottom = { LabSecondaryButton("Type the number", onType) },
    ) {
        if (isCameraOn) {
            Box(
                modifier = Modifier.fillMaxWidth().aspectRatio(3f / 4f).clip(MaterialTheme.shapes.medium).background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                val onSee = { barcode: String? ->
                    if (!isBusy) {
                        val result = filter.see(barcode, SystemClock.elapsedRealtime())
                        isSameAsBefore = result == ScanFilter.Result.SameAsBefore
                        if (result is ScanFilter.Result.Scanned) {
                            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                            onScan(result.barcode)
                        }
                    }
                }
                camera(isLit, onSee, { hasFailed = true }, Modifier.fillMaxSize())
                Box(
                    Modifier.fillMaxWidth(0.8f).aspectRatio(1.7f)
                        .border(3.dp, Color.White.copy(alpha = 0.9f), MaterialTheme.shapes.medium),
                )
            }
            Text(
                text = when {
                    isBusy -> "Looking it up…"
                    message != null -> message
                    isSameAsBefore -> "You just scanned this one. To scan it again, point away for a moment."
                    else -> "Hold the barcode inside the frame, about a hand's length away."
                },
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        } else if (hasFailed) {
            LabCard(title = "The camera didn't open") {
                LabHint("Another app may be using it, or camera access may be off for the whole phone. You can type the number instead.")
                LabSecondaryButton("Try again", { hasFailed = false })
            }
        } else {
            LabCard(title = "Scanning needs the camera") {
                LabHint("Barcodes are read on this phone. No picture is saved or sent anywhere.")
                LabButton(if (permission.needsSettings) "Open phone settings" else "Allow the camera", permission.ask)
                if (permission.needsSettings) LabHint("There, tap Permissions, Camera, then Allow only while using the app.")
            }
        }
    }
}

/** The phone doesn't know the food, and there was no answer online. */
@Composable
private fun NotReachedPage(barcode: String, onBack: () -> Unit, onRetry: () -> Unit, onAdd: () -> Unit) {
    LabScreen(
        title = "Not on this phone",
        onBack = onBack,
        bottom = {
            LabSecondaryButton("Try again", onRetry)
            LabButton("Add it from the label", onAdd)
        },
    ) {
        Text("No food on this phone has barcode ${barcode.trimStart('0')}, and Open Food Facts can't be reached right now.")
    }
}

/** For a barcode that is torn, wrinkled or too shiny to scan. */
@Composable
private fun TypeBarcode(
    digits: String,
    message: String?,
    isBusy: Boolean,
    onBack: () -> Unit,
    onEdit: (String) -> Unit,
    onDone: (List<String>) -> Unit,
) {
    var hasTypo by rememberSaveable { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val submit = {
        val barcodes = typedBarcode(digits)
        hasTypo = barcodes.isEmpty()
        if (!hasTypo) onDone(barcodes)
    }
    LabScreen(
        title = "Type barcode",
        onBack = onBack,
        bottom = { LabButton("Find food", submit, enabled = digits.isNotEmpty() && !isBusy) },
    ) {
        OutlinedTextField(
            value = digits,
            onValueChange = { typed ->
                hasTypo = false
                onEdit(typed.filter { it in '0'..'9' }.take(13))
            },
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
            textStyle = MaterialTheme.typography.headlineMedium,
            label = { Text("Number under the bars") },
            supportingText = {
                Text(
                    when {
                        isBusy -> "Looking it up…"
                        message != null -> message
                        hasTypo -> "That number doesn't add up. Check for a typo or a missing digit."
                        else -> "Type every digit, including the small ones at each end."
                    },
                )
            },
            isError = hasTypo,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { submit() }),
        )
    }
}

private class CameraPermission(val isGranted: Boolean, val needsSettings: Boolean, val ask: () -> Unit)

/** Asks once when the scanner first opens. After two refusals Android stops asking, and only its settings help. */
@Composable
private fun rememberCameraPermission(): CameraPermission {
    val context = LocalContext.current
    val activity = LocalActivity.current
    var isGranted by remember { mutableStateOf(context.hasCamera()) }
    var needsSettings by rememberSaveable { mutableStateOf(false) }
    var hasAsked by rememberSaveable { mutableStateOf(false) }
    // Android also says "can't ask again" when the first question was only dismissed, so that alone proves nothing.
    var wasRefused by rememberSaveable { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(RequestPermission()) { granted ->
        isGranted = granted
        needsSettings = !granted && wasRefused && activity?.canAskAgain() == false
        wasRefused = !granted
    }
    // The owner may be coming back from the phone's settings.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { isGranted = context.hasCamera() }
    LaunchedEffect(Unit) {
        if (!isGranted && !hasAsked) {
            hasAsked = true
            request.launch(Manifest.permission.CAMERA)
        }
    }
    return CameraPermission(isGranted, needsSettings) {
        if (needsSettings) context.openAppSettings() else request.launch(Manifest.permission.CAMERA)
    }
}

internal fun Context.hasCamera() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

private fun Activity.canAskAgain() = shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)

private fun Context.openAppSettings() =
    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

private const val STORE_LABEL =
    "The store printed this label for this one package, so its number can't be looked up. Search for the food by name instead."
