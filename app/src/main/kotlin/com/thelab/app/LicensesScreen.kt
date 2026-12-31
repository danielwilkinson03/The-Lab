package com.thelab.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.navigation3.runtime.NavKey
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable
data object Licenses : NavKey

/** Something made by others, whose license asks to come with the app. [file] is in `core/src/main/assets/licenses/`. */
internal class Credit(val title: String, val what: String, val file: String)

internal val CREDITS = listOf(
    Credit("Exercise demos", "The 3D body, its movements and its player are from TalktoFit 3D Exercises by Mustafa Cihat Aykaş, and some of the gym machines from gym3d by devteamdrew.", "ExerciseDemos-MIT.txt"),
    Credit("Body map", "Drawn from human-muscle-rig © 2026 Robin Neubauer, licensed under CC BY 4.0, adapted from BodyParts3D © The Database Center for Life Science.", "human-muscle-rig-CC-BY-4.0.txt"),
    Credit("Label reader", "Its models are changed copies of PP-OCRv6 small from PaddleOCR by the PaddlePaddle Authors: fewer characters and smaller numbers.", "PaddleOCR-Apache-2.0.txt"),
    Credit("ONNX Runtime", "Runs the label reader. By Microsoft.", "ONNXRuntime-MIT.txt"),
    Credit("Fonts", "Barlow and Barlow Condensed by the Barlow Project Authors.", "Barlow-OFL.txt"),
    Credit("Icons", "Material Icons by Google.", "MaterialIcons-Apache-2.0.txt"),
)

/** Who made the parts of the app that come from others, with their licenses. */
@Composable
fun LicensesScreen(onBack: () -> Unit) {
    val assets = LocalContext.current.assets
    LabScreen(title = "Licenses", onBack = onBack) {
        LabHint("The Lab uses work that others share for free. Thank you!")
        for (credit in CREDITS) {
            LabCard(title = credit.title) {
                LabHint(credit.what)
                var open by rememberSaveable(credit.file) { mutableStateOf(false) }
                LabSecondaryButton(if (open) "Hide the license" else "Show the license", onClick = { open = !open })
                if (open) {
                    val text by produceState("") { value = withContext(Dispatchers.IO) { assets.open("licenses/${credit.file}").bufferedReader().use { it.readText() } } }
                    Text(text, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
