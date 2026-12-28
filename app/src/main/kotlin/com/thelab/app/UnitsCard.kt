package com.thelab.app

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.thelab.core.data.LabStore
import com.thelab.core.data.PREFERENCES
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.preferences
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChoice
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberSaved
import kotlinx.coroutines.launch

@Composable
fun UnitsCard() {
    val store = LabStore.of(LocalContext.current)
    val scope = rememberCoroutineScope()
    var failed by remember { mutableStateOf(false) }
    val saved = rememberSaved { preferences() }
    LabCard(title = "Weight unit", icon = LabIcons.units) {
        LabHint("Changes how weights are shown. What you logged stays the same.")
        if (saved.unreadable) LabUnreadable()
        saved.value?.let { preferences ->
            LabChoice(WeightUnit.entries, preferences.weightUnit, { it.name.lowercase() }, { unit ->
                scope.launch {
                    failed = try {
                        store.edit { set(PREFERENCES, preferences().copy(weightUnit = unit)) }
                        false
                    } catch (_: Exception) {
                        true
                    }
                }
            })
            if (failed) Text("That didn't save. Nothing was changed. Try again.")
        }
    }
}
