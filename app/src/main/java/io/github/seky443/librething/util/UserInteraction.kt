package io.github.seky443.librething.util

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** When the user last touched or typed into any of the app's windows -- what puts auto sleep off.
 * Dialogs and sheets are windows of their own, which the activity doesn't hear about, so they
 * report here too. */
object UserInteraction {
    private val _lastAtMillis = MutableStateFlow(System.currentTimeMillis())
    val lastAtMillis: StateFlow<Long> = _lastAtMillis.asStateFlow()

    fun happened() {
        _lastAtMillis.value = System.currentTimeMillis()
    }
}

/** Reports every touch on this element, and on what's inside it, without taking it from anyone. */
fun Modifier.reportsUserInteraction(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) UserInteraction.happened()
        }
    }
}
