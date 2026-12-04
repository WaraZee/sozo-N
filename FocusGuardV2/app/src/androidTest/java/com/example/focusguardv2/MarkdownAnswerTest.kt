package com.example.focusguardv2

import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import com.example.focusguardv2.ui.MarkdownAnswer
import com.example.focusguardv2.ui.theme.FocusGuardV2Theme
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class MarkdownAnswerTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun displaysFixedMarkdownAndKatexFromLocalResources() {
        val equation = """\frac{\hbar^2}{2m}"""
        val markdown = """
            # 数式の確認
            **日本語**と \(\psi\) の混在。

            \[
            ${List(22) { equation }.joinToString("+")}
            \]

            <script>window.answerExecuted = true</script>

        """.trimIndent() + "\n\n" + "長い説明です。\n\n".repeat(50) + "回答の終わり。"
        val scroll = ScrollState(0)
        compose.setContent {
            FocusGuardV2Theme {
                Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(14.dp)) {
                    MarkdownAnswer(markdown)
                }
            }
        }

        val script = """
            (() => {
                const display = document.querySelector('.math-display');
                const width = document.documentElement.clientWidth;
                return {
                    local: location.href.startsWith('https://appassets.androidplatform.net/'),
                    japanese: document.querySelector('h1')?.textContent === '数式の確認' &&
                        document.querySelector('strong')?.textContent === '日本語',
                    inline: !!document.querySelector('.math-inline .katex'),
                    fraction: !!display?.querySelector('.mfrac'),
                    overflow: !!display && display.scrollWidth > width && getComputedStyle(display).overflowX === 'auto',
                    font: [...document.fonts].some(font => font.family.startsWith('KaTeX_') && font.status === 'loaded'),
                    end: !!document.body?.textContent.includes('回答の終わり。'),
                    safe: !window.answerExecuted
                };
            })()
        """.trimIndent()
        var lastResult = "No WebView"
        compose.waitUntil(conditionDescription = "fixed answer renders", timeoutMillis = 8_000) {
            val evaluated = CountDownLatch(1)
            var result = ""
            compose.activity.runOnUiThread {
                val webView = findWebView(compose.activity.window.decorView)
                if (webView == null) evaluated.countDown()
                else webView.evaluateJavascript(script) {
                    result = it.orEmpty()
                    evaluated.countDown()
                }
            }
            if (evaluated.await(1, TimeUnit.SECONDS) && result.isNotEmpty() && result != lastResult) {
                lastResult = result
                android.util.Log.d("FixedMathAnswerTest", result)
            }
            lastResult.startsWith("{") && !lastResult.contains("false")
        }
        compose.onRoot().performTouchInput { swipeUp() }
        compose.waitUntil(3_000) { scroll.value > 0 }
    }

    private fun findWebView(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findWebView(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }

    @Test
    fun rendersStudyAnswerAndScrollsToTheEnd() {
        val markdown = """
            # 微分の意味
            ## 説明
            ### 具体例
            **変化率** は *傾き* です。
            次の行。

            - 速度

            3. 距離

            ~~~python
            print(1)
            ~~~

        """.trimIndent() + "\n\n" + "長い説明です。\n\n".repeat(70) + "回答の終わり。"

        compose.setContent {
            FocusGuardV2Theme {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp)) {
                    MarkdownAnswer(markdown)
                }
            }
        }

        listOf("微分の意味", "説明", "具体例").forEach {
            compose.onNodeWithText(it).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        }
        listOf("変化率 は 傾き です。\n次の行。", "•", "3.", "print(1)").forEach {
            compose.onNodeWithText(it).assertExists()
        }
        compose.onNodeWithText("回答の終わり。").performScrollTo().assertIsDisplayed()
    }
}
