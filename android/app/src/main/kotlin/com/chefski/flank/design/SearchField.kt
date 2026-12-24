package com.chefski.flank.design

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.chefski.flank.R

/**
 * A round search field. While it is focused a Cancel button comes in beside it, which clears
 * the text and puts the keyboard away.
 *
 * @param opensFocused Whether the field takes focus as soon as it appears.
 * @param onSearch The keyboard's search key.
 * @param onFocusChange Not called for the state the field starts in.
 */
@Composable
fun SearchField(
    text: String,
    onTextChange: (String) -> Unit,
    prompt: String,
    modifier: Modifier = Modifier,
    showsCancel: Boolean = true,
    opensFocused: Boolean = false,
    focusRequester: FocusRequester = remember { FocusRequester() },
    onFocusChange: (Boolean) -> Unit = {},
    onSearch: () -> Unit = {},
    onCancel: () -> Unit = {},
) {
    val focus = LocalFocusManager.current
    val interactions = remember { MutableInteractionSource() }
    val isFocused by interactions.collectIsFocusedAsState()
    var hasBeenFocused by remember { mutableStateOf(false) }

    val field = rememberTextFieldState(text)
    // What the caller knows of the field. A text that differs from it was set from outside;
    // one that only lags behind the typing must not undo it.
    var reported by remember { mutableStateOf(text) }
    LaunchedEffect(text) {
        if (text == reported) return@LaunchedEffect
        reported = text
        field.setTextAndPlaceCursorAtEnd(text)
    }
    val report by rememberUpdatedState(onTextChange)
    LaunchedEffect(field) {
        snapshotFlow { field.text.toString() }.collect {
            if (it == reported) return@collect
            reported = it
            report(it)
        }
    }

    LaunchedEffect(Unit) { if (opensFocused) focusRequester.requestFocus() }
    LaunchedEffect(isFocused) {
        if (isFocused) hasBeenFocused = true
        if (hasBeenFocused) onFocusChange(isFocused)
    }

    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier
                .weight(1f)
                .background(Flank.controlFill, CircleShape)
                // The text line is only as tall as its words; a tap beside it means the field too.
                .pointerInput(Unit) { detectTapGestures { focusRequester.requestFocus() } }
                .defaultMinSize(minHeight = 48.dp)
                .padding(start = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlankIcon(
                R.drawable.ic_search,
                size = 20.dp,
                color = if (isFocused) Flank.colors.ink else Flank.colors.inkSoft,
            )
            BasicTextField(
                state = field,
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester)
                    .semantics { contentDescription = prompt },
                textStyle = Type.body.medium.copy(color = Flank.colors.ink),
                lineLimits = TextFieldLineLimits.SingleLine,
                cursorBrush = SolidColor(Flank.colors.ink),
                interactionSource = interactions,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Search,
                ),
                onKeyboardAction = {
                    onSearch()
                    focus.clearFocus()
                },
                decorator = { inner ->
                    Box(Modifier.padding(vertical = 12.dp), contentAlignment = Alignment.CenterStart) {
                        if (field.text.isEmpty()) {
                            Text(prompt, style = Type.body.medium, color = Flank.colors.inkSoft, maxLines = 1)
                        }
                        inner()
                    }
                },
            )
            AnimatedVisibility(
                text.isNotEmpty(),
                enter = fadeIn(Motion.reduced()) + scaleIn(Motion.pop(), 0.4f),
                exit = fadeOut(Motion.leave()) + scaleOut(Motion.press(), 0.4f),
            ) {
                Box(
                    Modifier
                        .size(48.dp)
                        .pressable(Press.Pill) { onTextChange("") }
                        .semantics { contentDescription = "Clear text" },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.size(20.dp).background(Flank.colors.inkSoft, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        FlankIcon(R.drawable.ic_close, size = 14.dp, color = Flank.controlFill)
                    }
                }
            }
            if (text.isEmpty()) Box(Modifier.size(6.dp))
        }
        AnimatedVisibility(
            showsCancel && (isFocused || (opensFocused && !hasBeenFocused)),
            enter = expandHorizontally(Motion.move()) + fadeIn(Motion.settle(120)),
            exit = shrinkHorizontally(Motion.move()) + fadeOut(Motion.leave()),
        ) {
            Box(
                Modifier
                    .padding(start = 14.dp)
                    .pressable(Press.Pill) {
                        onTextChange("")
                        focus.clearFocus()
                        onCancel()
                    }
                    .defaultMinSize(minHeight = 48.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("Cancel", style = Type.body.semibold, color = Flank.colors.ink, maxLines = 1)
            }
        }
    }
}

/** Puts the keyboard away once a finger moves the [list]: what was typed for is being read then. */
@Composable
fun HidesKeyboardOnDrag(list: LazyListState) {
    val focus = LocalFocusManager.current
    LaunchedEffect(list) {
        list.interactionSource.interactions.collect { if (it is DragInteraction.Start) focus.clearFocus() }
    }
}
