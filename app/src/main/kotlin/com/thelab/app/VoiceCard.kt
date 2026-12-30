package com.thelab.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.thelab.core.Voice
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChips
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons

/** How the app talks, with an example that changes along. */
@Composable
fun VoiceCard() {
    val app = LocalContext.current.applicationContext
    var voice by remember { mutableStateOf(Voice.of(app)) }
    LabCard(title = "Voice", icon = LabIcons.voice) {
        LabHint("How the app talks in notifications and the weekly review. Numbers and warnings stay exact.")
        LabChips(Voice.entries, listOf(voice), { it.label }, {
            voice = it
            Voice.choose(app, it)
        })
        LabHint("An example, with made-up numbers:")
        // As high as the longest one, so that nothing below moves when another is picked.
        Text(
            VOICE_EXAMPLE.inVoice(voice, 0).orEmpty(), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.titleMedium, minLines = 4,
        )
    }
}
