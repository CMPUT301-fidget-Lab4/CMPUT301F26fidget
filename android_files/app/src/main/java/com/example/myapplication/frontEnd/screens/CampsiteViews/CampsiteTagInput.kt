package com.example.myapplication.frontEnd.screens.campsiteViews

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import com.example.myapplication.features.campsite.normalizeCampsiteTags
import com.example.myapplication.frontEnd.theme.AppLayout

/** Restores the committed tags, including an empty list after removing all existing tags. */
internal val CampsiteTagSaver = Saver<List<String>, ArrayList<String>>(
    save = { ArrayList(it) },
    restore = { it }
)

/**
 * Accepts one tag at a time. Enter or the keyboard's Done action adds [draft] to [tags] and
 * clears the field. Each chip has an accessible remove action. The form owns both values
 * so it can include the last typed tag if the user saves while the field still has text.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CampsiteTagInput(
    tags: List<String>,
    draft: String,
    onTagsChange: (List<String>) -> Unit,
    onDraftChange: (String) -> Unit,
    fieldTag: String
) {
    val addTag = {
        onTagsChange(normalizeCampsiteTags(tags + draft))
        onDraftChange("")
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(AppLayout.Small)
    ) {
        OutlinedTextField(
            value = draft,
            onValueChange = onDraftChange,
            label = { Text("Tags (optional)") },
            supportingText = { Text("Press Enter or Done to add a tag") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { addTag() }),
            modifier = Modifier.fillMaxWidth().testTag(fieldTag).onPreviewKeyEvent { event ->
                if (event.key != Key.Enter) return@onPreviewKeyEvent false
                if (event.type == KeyEventType.KeyUp) addTag()
                true
            }
        )

        if (tags.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(AppLayout.Small)) {
                for (tag in tags) {
                    InputChip(
                        selected = false,
                        onClick = { onTagsChange(tags - tag) },
                        label = { Text(tag, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        trailingIcon = {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "Remove tag $tag",
                                modifier = Modifier.size(InputChipDefaults.IconSize)
                            )
                        },
                        colors = InputChipDefaults.inputChipColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                        ),
                        border = null,
                        modifier = Modifier.testTag("${fieldTag}_remove_$tag")
                    )
                }
            }
        }
    }
}
