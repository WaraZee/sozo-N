package com.example.focusguardv2.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.foundation.BorderStroke

@Composable
fun StudyChatScreen(chat: StudyChatViewModel, onSettings: () -> Unit) {
    val listState = rememberLazyListState()
    val turns = chat.turns
    val pending = chat.pending
    val messageCount = turns.size * 2 + (if (pending == null) 0 else 1)
    var shownCount by rememberSaveable { mutableIntStateOf(0) }
    val keyboard = LocalSoftwareKeyboardController.current
    val colors = MaterialTheme.colorScheme
    LaunchedEffect(messageCount) {
        if (messageCount > 0 && shownCount != messageCount) listState.scrollToItem(messageCount - 1)
        shownCount = messageCount
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (turns.isEmpty() && pending == null) {
                item {
                    StudyPanel {
                        ManekinekoMark(Modifier.size(46.dp))
                        Text("何を学びますか？", style = MaterialTheme.typography.headlineSmall)
                        Text("分からないところや、もう少し深く知りたいことを質問できます。",
                            color = colors.onSurfaceVariant)
                        if (!chat.keyConfigured) TextButton(onClick = onSettings) { Text("APIキー登録へ") }
                        listOf("微分の意味を教えて", "現在完了と過去形の違いは？", "この問題のヒントを考えて").forEach { example ->
                            OutlinedButton(onClick = { chat.edit(example) }, modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(13.dp)) {
                                Text(example, Modifier.weight(1f))
                                Icon(FocusIcons.Next, null, Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
            items(turns.size * 2) { index ->
                val turn = turns[index / 2]
                if (index % 2 == 0) ChatBubble(turn.question, fromUser = true)
                else ChatBubble(turn.answer, fromUser = false)
            }
            if (pending != null) {
                item { ChatBubble(pending, fromUser = true) }
            }
        }
        if (pending != null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text("回答を待っています…", Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                .semantics { liveRegion = LiveRegionMode.Polite })
        }
        chat.error?.let { error ->
            Text(error, Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                .semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
        }
        Surface(color = colors.surface) {
            Column {
                HorizontalDivider(color = colors.outlineVariant)
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    OutlinedTextField(
                        value = if (pending == null) chat.draft else "",
                        onValueChange = chat::edit,
                        modifier = Modifier.weight(1f),
                        label = { Text("質問を入力") },
                        shape = RoundedCornerShape(20.dp),
                        maxLines = 4,
                        enabled = pending == null,
                    )
                    FilledIconButton(
                        onClick = {
                            keyboard?.hide()
                            chat.send()
                        },
                        enabled = pending == null && !chat.settingsBusy && chat.draft.isNotBlank(),
                        modifier = Modifier.size(52.dp),
                    ) { Icon(FocusIcons.Send, "送信") }
                }
            }
        }
    }
}

@Composable
private fun ChatBubble(text: String, fromUser: Boolean) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = if (fromUser) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            if (fromUser) "あなた" else "Gemini",
            style = MaterialTheme.typography.labelMedium,
        )
        Surface(
            modifier = Modifier.fillMaxWidth(if (fromUser) 0.85f else 1f),
            color = if (fromUser) colors.primaryContainer else colors.surface,
            contentColor = if (fromUser) colors.onPrimaryContainer else colors.onSurface,
            shape = RoundedCornerShape(18.dp),
            border = if (fromUser) null else BorderStroke(1.dp, colors.outlineVariant),
        ) {
            SelectionContainer(Modifier.padding(14.dp)) {
                if (fromUser) Text(text, style = MaterialTheme.typography.bodyLarge)
                else MarkdownAnswer(text)
            }
        }
    }
}
