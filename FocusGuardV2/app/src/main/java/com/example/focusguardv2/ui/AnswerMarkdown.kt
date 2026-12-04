package com.example.focusguardv2.ui

import org.commonmark.internal.util.Escaping
import org.commonmark.node.CustomBlock
import org.commonmark.node.CustomNode
import org.commonmark.node.Image
import org.commonmark.node.Link
import org.commonmark.node.Node
import org.commonmark.node.Text
import org.commonmark.parser.IncludeSourceSpans
import org.commonmark.parser.Parser
import org.commonmark.parser.SourceLine
import org.commonmark.parser.beta.InlineContentParser
import org.commonmark.parser.beta.InlineContentParserFactory
import org.commonmark.parser.beta.InlineParserState
import org.commonmark.parser.beta.ParsedInline
import org.commonmark.parser.block.AbstractBlockParser
import org.commonmark.parser.block.AbstractBlockParserFactory
import org.commonmark.parser.block.BlockContinue
import org.commonmark.parser.block.BlockStart
import org.commonmark.parser.block.MatchedBlockParser
import org.commonmark.parser.block.ParserState

private val answerParser = Parser.builder()
    .includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES)
    .customInlineContentParserFactory(FormulaInlineParser)
    .customBlockParserFactory(FormulaBlocks)
    .build()

internal fun parseAnswerMarkdown(text: String): Node =
    answerParser.parse(text).also { it.convertBareBrackets(text) }

internal class AnswerFormula(val source: String, val display: Boolean) : CustomNode()

internal class AnswerFormulaBlock : CustomBlock() {
    var source: String = ""
    var closed = false
}

internal fun Node.children(): Sequence<Node> = generateSequence(firstChild) { it.next }

private val latexSignal = Regex("""\\[A-Za-z]+|[_^]\{|[A-Za-z0-9}]\^\d""")
private val bareBrackets = Regex("""(?<!\\)\[([^\[\]\r\n]+)](?![\[(])""")

// CommonMark handles '[' ahead of custom inline parsers because it can open a link.
// Only inspect surviving prose nodes and use their source to keep TeX escapes intact.
private fun Node.convertBareBrackets(markdown: String) {
    for (child in children().toList()) {
        when (child) {
            is Link, is Image -> Unit
            is Text -> {
                if ('[' !in child.literal) continue
                val spans = child.sourceSpans
                val start = spans.firstOrNull()?.inputIndex ?: continue
                val last = spans.last()
                val raw = markdown.substring(start, last.inputIndex + last.length)
                if ('\n' in raw || Escaping.unescapeString(raw) != child.literal) continue
                val matches = bareBrackets.findAll(raw).filter { latexSignal.containsMatchIn(it.groupValues[1]) }
                var offset = 0
                for (match in matches) {
                    if (offset < match.range.first) {
                        child.insertBefore(Text(Escaping.unescapeString(raw.substring(offset, match.range.first))))
                    }
                    child.insertBefore(AnswerFormula(match.groupValues[1].trim(), display = true))
                    offset = match.range.last + 1
                }
                if (offset == 0) continue
                if (offset < raw.length) child.insertBefore(Text(Escaping.unescapeString(raw.substring(offset))))
                child.unlink()
            }
            else -> child.convertBareBrackets(markdown)
        }
    }
}

private object FormulaBlocks : AbstractBlockParserFactory() {
    override fun tryStart(state: ParserState, matchedBlockParser: MatchedBlockParser): BlockStart? {
        if (state.indent >= 4) return BlockStart.none()
        val line = state.line.content
        val opener = line.subSequence(state.nextNonSpaceIndex, line.length).toString().trimEnd()
        val closer = when (opener) {
            "$$" -> "$$"
            "\\[" -> "\\]"
            else -> return BlockStart.none()
        }
        return BlockStart.of(FormulaBlockParser(opener, closer)).atIndex(line.length)
    }
}

private class FormulaBlockParser(private val opener: String, private val closer: String) : AbstractBlockParser() {
    private val formula = AnswerFormulaBlock()
    private val lines = mutableListOf<String>()

    override fun getBlock() = formula

    override fun tryContinue(state: ParserState): BlockContinue {
        val line = state.line.content.toString().substring(state.index)
        if (line.trim() == closer) {
            formula.closed = true
            return BlockContinue.finished()
        }
        return BlockContinue.atIndex(state.index)
    }

    override fun addLine(line: SourceLine) {
        lines += line.content.toString()
    }

    override fun closeBlock() {
        // The opening line is intentionally consumed to its end.
        val body = lines.drop(1).joinToString("\n").trim()
        formula.source = if (formula.closed) body else "$opener\n$body"
    }
}

/** Parse math before Markdown punctuation can reinterpret backslashes or subscripts. */
private object FormulaInlineParser : InlineContentParserFactory, InlineContentParser {
    override fun getTriggerCharacters() = setOf('$', '\\', '(')

    override fun create(): InlineContentParser = this

    override fun tryParse(state: InlineParserState): ParsedInline? {
        val scanner = state.scanner()
        val closer = when {
            scanner.next("$$") -> "$$"
            scanner.next("\\[") -> "\\]"
            scanner.next("\\(") -> "\\)"
            scanner.next('$') -> "$"
            scanner.next('(') -> ")"
            else -> return ParsedInline.none()
        }
        val bare = closer == ")"
        val display = closer == "$$" || closer == "\\]"
        if (closer == "$" && scanner.peek().isWhitespace()) return ParsedInline.none()
        val start = scanner.position()
        var nesting = 0
        while (scanner.hasNext()) {
            val end = scanner.position()
            if (nesting == 0 && scanner.next(closer)) {
                val literal = scanner.getSource(start, end).content
                val source = literal.trim()
                if (source.isEmpty() || closer == "$" && (scanner.peek().isDigit() || literal.last().isWhitespace())) {
                    return ParsedInline.none()
                }
                if (bare && !latexSignal.containsMatchIn(source)) {
                    return ParsedInline.none()
                }
                return ParsedInline.of(AnswerFormula(source, display), scanner.position())
            }
            if (!display && (scanner.peek() == '\n' || scanner.peek() == '\u0060')) break
            // A backslash followed by punctuation escapes a potential closing delimiter.
            if (scanner.next('\\')) {
                if (scanner.peek() in "$\\)]") scanner.next()
            } else {
                if (bare && scanner.peek() == '(') nesting++
                else if (bare && nesting > 0 && scanner.peek() == ')') nesting--
                scanner.next()
            }
        }
        return ParsedInline.none()
    }
}
