package com.thelab.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.thelab.core.data.LabStore
import com.thelab.core.data.PREFERENCES
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.preferences
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabChoice
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabUnreadable
import com.thelab.core.ui.rememberSaved
import kotlinx.coroutines.launch

@Composable
fun UnitsCard() {
    val store = LabStore.of(LocalContext.current)
    val scope = rememberCoroutineScope()
    val saved = rememberSaved { preferences() }
    LabCard(title = "Weight unit") {
        LabHint("Changes how weights are shown. What you logged stays the same.")
        if (saved.unreadable) LabUnreadable()
        saved.value?.let { preferences ->
            LabChoice(WeightUnit.entries, preferences.weightUnit, { it.name.lowercase() }, { unit ->
                scope.launch { store.edit { set(PREFERENCES, preferences().copy(weightUnit = unit)) } }
            })
        }
    }
}
