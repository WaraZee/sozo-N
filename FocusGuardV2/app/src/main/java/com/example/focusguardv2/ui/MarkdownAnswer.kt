package com.example.focusguardv2.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import org.commonmark.node.BlockQuote
import org.commonmark.node.Code
import org.commonmark.node.Emphasis
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.ListBlock
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text as MarkdownText
import org.commonmark.node.ThematicBreak

@Composable
internal fun MarkdownAnswer(markdown: String) {
    val document = remember(markdown) { parseAnswerMarkdown(markdown) }
    val hasFormula = remember(document) { document.containsFormula() }
    if (hasFormula) {
        FormulaAnswerView(document) { NativeMarkdownAnswer(markdown, document) }
    } else {
        NativeMarkdownAnswer(markdown, document)
    }
}

@Composable
private fun NativeMarkdownAnswer(markdown: String, document: Node) {
    if (document.firstChild == null) {
        Text(markdown, style = MaterialTheme.typography.bodyLarge)
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            document.children().forEach { MarkdownBlock(it) }
        }
    }
}

@Composable
private fun MarkdownBlock(node: Node) {
    val typography = MaterialTheme.typography
    when (node) {
        is Heading -> {
            val style = when (node.level) {
                1 -> typography.headlineSmall
                2 -> typography.titleLarge
                else -> typography.titleMedium
            }
            Text(inlineText(node), modifier = Modifier.semantics { heading() },
                style = style, fontWeight = FontWeight.Bold)
        }
        is Paragraph -> {
            val formula = node.firstChild as? AnswerFormula
            if (formula?.display == true && formula.next == null) {
                Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                    Text(formula.source, Modifier.padding(10.dp),
                        style = typography.bodyLarge, fontFamily = FontFamily.Serif)
                }
            } else {
                Text(inlineText(node), style = typography.bodyLarge)
            }
        }
        is AnswerFormulaBlock -> CodeBlock(node.source)
        is ListBlock -> {
            val orderedStart = (node as? OrderedList)?.markerStartNumber
            Column(verticalArrangement = Arrangement.spacedBy(if (node.isTight) 4.dp else 10.dp)) {
                node.children().forEachIndexed { index, item ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (orderedStart != null) (orderedStart + index).toString() + "." else "•",
                            style = typography.bodyLarge)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            item.children().forEach { MarkdownBlock(it) }
                        }
                    }
                }
            }
        }
        is FencedCodeBlock -> CodeBlock(node.literal)
        is IndentedCodeBlock -> CodeBlock(node.literal)
        is BlockQuote -> Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            shape = RoundedCornerShape(8.dp),
        ) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                node.children().forEach { MarkdownBlock(it) }
            }
        }
        is ThematicBreak -> HorizontalDivider()
        is HtmlBlock -> Text(node.literal, style = typography.bodyLarge)
        else -> node.children().forEach { MarkdownBlock(it) }
    }
}

@Composable
private fun CodeBlock(code: String) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest) {
        Text(code.removeSuffix("\n"),
            Modifier.horizontalScroll(rememberScrollState()).padding(10.dp),
            fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium, softWrap = false)
    }
}

@Composable
private fun inlineText(node: Node): AnnotatedString {
    val colors = MaterialTheme.colorScheme
    return remember(node, colors.primary, colors.surfaceContainerHighest) {
        buildAnnotatedString {
            appendInline(node, SpanStyle(fontFamily = FontFamily.Monospace,
                color = colors.primary, background = colors.surfaceContainerHighest))
        }
    }
}

private fun AnnotatedString.Builder.appendInline(node: Node, codeStyle: SpanStyle) {
    when (node) {
        is MarkdownText -> append(node.literal)
        is HtmlInline -> append(node.literal)
        is SoftLineBreak, is HardLineBreak -> append('\n')
        is Code -> withStyle(codeStyle) { append(node.literal) }
        is AnswerFormula -> withStyle(SpanStyle(fontFamily = FontFamily.Serif)) {
            append(node.source)
        }
        is StrongEmphasis -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
            node.children().forEach { appendInline(it, codeStyle) }
        }
        is Emphasis -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
            node.children().forEach { appendInline(it, codeStyle) }
        }
        else -> node.children().forEach { appendInline(it, codeStyle) }
    }
}
