package com.example.focusguardv2.ui

import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.Emphasis
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnswerMarkdownTest {
    @Test
    fun parsesStudyAnswerWithHeadingsEmphasisListsBreaksAndCode() {
        val document = parseAnswerMarkdown(
            """
                # 微分
                ## 意味
                ### 具体例
                **変化率** は *傾き* です。
                次の行。\
                さらに次の行。

                - 速度
                - 接線

                3. 入力
                4. 出力

                `f(x)`

                ~~~python
                print(1)
                ~~~
            """.trimIndent(),
        )
        val nodes = descendants(document).toList()
        assertEquals(listOf(1, 2, 3), nodes.filterIsInstance<Heading>().map { it.level })
        assertEquals(3, nodes.filterIsInstance<OrderedList>().single().markerStartNumber)
        assertEquals("f(x)", nodes.filterIsInstance<Code>().single().literal)
        assertEquals("print(1)\n", nodes.filterIsInstance<FencedCodeBlock>().single().literal)
        assertTrue(nodes.any { it is StrongEmphasis })
        assertTrue(nodes.any { it is Emphasis })
        assertTrue(nodes.any { it is BulletList })
        assertTrue(nodes.any { it is HardLineBreak })
        assertTrue(nodes.any { it is SoftLineBreak })
    }

    @Test
    fun protectsLatexFromMarkdownAndKeepsCodeAndCurrencyLiteral() {
        val document = parseAnswerMarkdown(
            """
                \(x^2\) と ${'$'}x_1${'$'}。 `${'$'}x^2${'$'}`。 ${'$'}5 から ${'$'}10。

                \[
                \lim_{h\to0} \frac{f(x+h)-f(x)}{h}
                \]

                $$ \sqrt{x} $$
            """.trimIndent(),
        )
        val nodes = descendants(document).toList()
        val formulas = nodes.filterIsInstance<AnswerFormula>()
        assertEquals(listOf(false, false, true), formulas.map { it.display })
        assertEquals(listOf("x^2", "x_1", "\\sqrt{x}"), formulas.map { it.source })
        assertEquals("\\lim_{h\\to0} \\frac{f(x+h)-f(x)}{h}",
            nodes.filterIsInstance<AnswerFormulaBlock>().single().source)
        assertEquals("\$x^2\$", nodes.filterIsInstance<Code>().single().literal)
    }

    @Test
    fun escapesUntrustedHtmlAndPreservesMatrixRows() {
        val matrix = "\\begin{pmatrix}1&2\\\\3&4\\end{pmatrix}"
        val document = parseAnswerMarkdown("**解答** (\\psi) [\\nabla^2]\n\n$$\n$matrix\n$$\n\n<script>alert(1)</script>")
        val html = renderFormulaAnswer(document)
        assertTrue(html.contains("<strong>解答</strong>"))
        assertTrue(html.contains("""class="math math-inline">\\psi""".replace("\\\\", "\\")))
        assertTrue(html.contains("""class="math math-display">\\nabla^2""".replace("\\\\", "\\")))
        assertTrue(html.contains(matrix.replace("&", "&amp;")))
        assertTrue(html.contains("&lt;script&gt;"))
        assertFalse(html.contains("<script>alert"))
    }

    private fun descendants(node: Node): Sequence<Node> = sequence {
        yield(node)
        var child = node.firstChild
        while (child != null) {
            yieldAll(descendants(child))
            child = child.next
        }
    }
}
