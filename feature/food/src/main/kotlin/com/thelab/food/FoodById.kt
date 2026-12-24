package com.thelab.food

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabScreen
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.food.library.Food
import com.thelab.food.library.FoodLibrary
import kotlinx.coroutines.CancellationException

/** Looks up the food a screen was opened for. Android can reopen that screen long after, when the food may be gone. */
@Composable
fun FoodById(id: String, onBack: () -> Unit, content: @Composable (Food) -> Unit) {
    val library = FoodLibrary.of(LocalContext.current)
    var attempt by remember { mutableIntStateOf(0) }
    val result by produceState<Result<Food?>?>(null, id, attempt) {
        value = null
        value = try {
            Result.success(library.find(id))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    val food = result?.getOrNull()
    if (food != null) {
        content(food)
        return
    }
    LabScreen(title = "How much?", onBack = onBack) {
        when {
            result == null -> LabHint(PREPARING)
            result?.isFailure == true -> CannotOpen(onRetry = { attempt++ })
            else -> LabHint("This food is no longer in the food list. Go back and search for it again.")
        }
    }
}

internal const val PREPARING = "Getting the food list ready. After an update, this takes a few seconds."

@Composable
internal fun CannotOpen(onRetry: () -> Unit) {
    LabHint("The food list couldn't be opened. If your phone is almost full, free up 200 MB and try again.")
    LabSecondaryButton("Try again", onClick = onRetry)
}
