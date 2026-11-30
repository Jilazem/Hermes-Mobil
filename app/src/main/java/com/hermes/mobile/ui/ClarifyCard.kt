package com.hermes.mobile.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.hermes.mobile.ChatItem
import com.hermes.mobile.data.clarifyAnswer
import com.hermes.mobile.ui.theme.HermesColors

/** (card key, answer) → ChatViewModel.answerClarify. Provided where ChatScreen is hosted. */
val LocalClarifyResponder = staticCompositionLocalOf<(String, String) -> Unit> { { _, _ -> } }

/**
 * The desktop's multiple-choice question card on the phone. Each option is a full-width row
 * (≥ 48 dp touch target, radio for single choice, checkbox for multi-select); "Diğer" takes a
 * typed answer. Once answered — here or on another device — the card locks and shows the answer.
 */
@Composable
internal fun ClarifyCard(item: ChatItem.Clarify, onAnswer: (String, String) -> Unit) {
    val prompt = item.prompt
    var picked by rememberSaveable(item.key) { mutableStateOf(setOf<String>()) }
    var other by rememberSaveable(item.key) { mutableStateOf("") }
    var otherOpen by rememberSaveable(item.key) { mutableStateOf(prompt.choices.isEmpty()) }
    val locked = item.answered != null || item.sending
    val answer = clarifyAnswer(prompt, picked, if (otherOpen) other else "")

    Column(
        Modifier
            .fillMaxWidth()
            .border(1.dp, HermesColors.Border, MaterialTheme.shapes.medium)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(S.t2("Ajan soruyor", "The agent asks"), style = MaterialTheme.typography.labelSmall, color = HermesColors.TextSecondary)
        Text(prompt.question, style = MaterialTheme.typography.bodyLarge, color = HermesColors.TextPrimary)
        if (prompt.multiSelect && prompt.choices.isNotEmpty())
            Text(S.t2("Birden fazla seçebilirsin", "You can pick several"), style = MaterialTheme.typography.labelSmall, color = HermesColors.TextMuted)

        prompt.choices.forEach { choice ->
            val selected = choice in picked
            val rowModifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .let {
                    if (prompt.multiSelect) it.toggleable(selected, enabled = !locked, role = Role.Checkbox) { on ->
                        picked = if (on) picked + choice else picked - choice
                    } else it.selectable(selected, enabled = !locked, role = Role.RadioButton) {
                        picked = setOf(choice); otherOpen = false
                    }
                }
            Row(rowModifier, verticalAlignment = Alignment.CenterVertically) {
                if (prompt.multiSelect) Checkbox(selected, onCheckedChange = null, enabled = !locked)
                else RadioButton(selected, onClick = null, enabled = !locked)
                Spacer(Modifier.width(8.dp))
                Text(choice, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            }
        }

        if (prompt.choices.isNotEmpty() && !locked) Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable {
                otherOpen = !otherOpen
                if (otherOpen && !prompt.multiSelect) picked = emptySet()
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (prompt.multiSelect) Checkbox(otherOpen, onCheckedChange = null) else RadioButton(otherOpen, onClick = null)
            Spacer(Modifier.width(8.dp))
            Text(S.t2("Diğer — kendim yazayım", "Other — type my own"), style = MaterialTheme.typography.bodyMedium)
        }
        if (otherOpen && !locked) OutlinedTextField(
            other, { other = it.take(4000) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(S.t2("Yanıtın", "Your answer")) },
            minLines = 1, maxLines = 6,
        )

        when {
            item.answered != null -> Text("✓ " + item.answered, style = MaterialTheme.typography.bodySmall, color = HermesColors.TextSecondary)
            item.sending -> LinearProgressIndicator(Modifier.fillMaxWidth())
            else -> Button(
                enabled = answer != null,
                onClick = { answer?.let { onAnswer(item.key, it) } },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text(S.t2("Gönder", "Send")) }
        }
    }
}
