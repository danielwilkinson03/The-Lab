package com.thelab.habits

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.TimePickerDialogDefaults
import androidx.compose.material3.TimePickerDisplayMode
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.thelab.core.isShown
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabIcons
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.core.ui.LabSwitchRow
import com.thelab.core.ui.rememberNotificationPermission
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Where the clock starts for a new reminder. */
private val EVENING = LocalTime.of(20, 0)

/** Such as "8:30 PM", or "20:30" on a phone set to 24 hours. */
internal fun LocalTime.text(context: Context): String =
    format(DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a", Locale.US))

/** Sets when to be reminded. [time] is `null` without a reminder. Android is asked for permission once there is a time. */
@Composable
internal fun ReminderCard(time: LocalTime?, onChange: (LocalTime?) -> Unit) {
    if (!isShown(HabitsFeature.REMINDERS)) return
    var choosing by rememberSaveable { mutableStateOf(false) }
    val permission = rememberNotificationPermission()
    LabCard(title = "Reminder", icon = LabIcons.reminder) {
        LabSwitchRow("Remind me", time != null, { if (it) choosing = true else onChange(null) })
        if (time != null) {
            LabSecondaryButton("At ${time.text(LocalContext.current)}", onClick = { choosing = true })
            LabHint("Only on days when it isn't done by then.")
            if (!permission.allowed) AllowNotifications(permission.ask)
        }
    }
    if (choosing) {
        ChooseTime(time ?: EVENING, onCancel = { choosing = false }) {
            choosing = false
            onChange(it)
            if (!permission.allowed) permission.ask()
        }
    }
}

/** On the Habits page while reminders are set that Android doesn't show, such as after moving to a new phone. */
@Composable
internal fun RemindersBlockedCard() {
    val permission = rememberNotificationPermission()
    if (!permission.allowed) LabCard(title = "Your reminders can't show", icon = LabIcons.warning) { AllowNotifications(permission.ask) }
}

@Composable
private fun AllowNotifications(ask: () -> Unit) {
    LabHint("Android doesn't let The Lab show notifications yet.")
    TextButton(onClick = ask) { Text("Allow notifications") }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChooseTime(start: LocalTime, onCancel: () -> Unit, onChoose: (LocalTime) -> Unit) {
    val state = rememberTimePickerState(start.hour, start.minute, DateFormat.is24HourFormat(LocalContext.current))
    var mode by remember { mutableStateOf(TimePickerDisplayMode.Picker) }
    TimePickerDialog(
        onDismissRequest = onCancel,
        confirmButton = { TextButton({ onChoose(LocalTime.of(state.hour, state.minute)) }) { Text("OK") } },
        dismissButton = { TextButton(onCancel) { Text("Cancel") } },
        title = { TimePickerDialogDefaults.Title(mode) },
        modeToggleButton = {
            TimePickerDialogDefaults.DisplayModeToggle(
                onDisplayModeChange = { mode = if (mode == TimePickerDisplayMode.Picker) TimePickerDisplayMode.Input else TimePickerDisplayMode.Picker },
                displayMode = mode,
            )
        },
    ) {
        if (mode == TimePickerDisplayMode.Picker) TimePicker(state) else TimeInput(state)
    }
}
