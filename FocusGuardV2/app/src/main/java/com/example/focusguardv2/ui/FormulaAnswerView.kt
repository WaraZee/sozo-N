package com.example.focusguardv2.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.commonmark.node.Image
import org.commonmark.node.Link
import org.commonmark.node.Node
import org.commonmark.renderer.NodeRenderer
import org.commonmark.renderer.html.HtmlNodeRendererContext
import org.commonmark.renderer.html.HtmlRenderer
import java.io.ByteArrayInputStream
import java.io.IOException
import kotlin.math.ceil

private const val assetHost = "appassets.androidplatform.net"
private const val assetPrefix = "/assets/math/"
private const val answerPath = "${assetPrefix}answer.html"
private const val answerUrl = "https://$assetHost$answerPath"
private val mathFont = Regex("katex/fonts/KaTeX_[A-Za-z0-9_-]+\\.woff2")

internal fun Node.containsFormula(): Boolean =
    this is AnswerFormula || this is AnswerFormulaBlock && closed || children().any { it.containsFormula() }

private val htmlRenderer = HtmlRenderer.builder()
    .escapeHtml(true)
    .sanitizeUrls(true)
    .softbreak("<br>\n")
    .nodeRendererFactory(::FormulaHtmlRenderer)
    .build()

private class FormulaHtmlRenderer(private val context: HtmlNodeRendererContext) : NodeRenderer {
    override fun getNodeTypes(): Set<Class<out Node>> = setOf(
        AnswerFormula::class.java, AnswerFormulaBlock::class.java, Link::class.java, Image::class.java,
    )

    override fun render(node: Node) {
        when (node) {
            is AnswerFormula -> writeFormula(node.source, node.display)
            is AnswerFormulaBlock -> if (node.closed) writeFormula(node.source, true) else {
                context.writer.tag("pre")
                context.writer.text(node.source)
                context.writer.tag("/pre")
            }
            // Retain the label/alt text without opening a link or loading an image.
            else -> node.children().forEach(context::render)
        }
    }

    private fun writeFormula(source: String, display: Boolean) {
        val kind = if (display) "math-display" else "math-inline"
        context.writer.tag("span", mapOf("class" to "math $kind"))
        context.writer.text(source)
        context.writer.tag("/span")
    }
}

internal fun renderFormulaAnswer(document: Node): String = """
    <!doctype html>
    <html lang="ja">
    <head>
      <meta charset="utf-8">
      <meta name="viewport" content="width=device-width, initial-scale=1">
      <meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; font-src 'self'; img-src 'none'; connect-src 'none'; base-uri 'none'; form-action 'none'">
      <link rel="stylesheet" href="katex/katex.min.css">
      <link rel="stylesheet" href="answer.css">
      <script defer src="katex/katex.min.js"></script>
      <script defer src="answer.js"></script>
    </head>
    <body>${htmlRenderer.render(document)}</body>
    </html>
""".trimIndent()

@Composable
internal fun FormulaAnswerView(document: Node, fallback: @Composable () -> Unit) {
    val html = remember(document) { renderFormulaAnswer(document) }
    var height by remember(html) { mutableIntStateOf(0) }
    var unavailable by remember(html) { mutableStateOf(false) }
    val textZoom = (LocalDensity.current.fontScale * 100).toInt()
    Box(Modifier.fillMaxWidth()) {
        if (unavailable || height == 0) fallback()
        if (!unavailable) {
            key(html) {
                AndroidView(
                    factory = { context ->
                        MathWebView(context, html, onHeight = { height = it }, onFailure = { unavailable = true }).apply {
                            settings.textZoom = textZoom
                            loadUrl(answerUrl)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(height.coerceAtLeast(1).dp),
                    update = { view ->
                        if (view.settings.textZoom != textZoom) {
                            view.settings.textZoom = textZoom
                            view.measurePage()
                        }
                    },
                    onRelease = { it.release() },
                )
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
private class MathWebView(
    context: Context,
    html: String,
    private val onHeight: (Int) -> Unit,
    private val onFailure: () -> Unit,
) : WebView(context) {
    private var loaded = false
    private var released = false
    private var failed = false
    private var ready = false
    private var measurement = 0
    private val answerBytes = html.toByteArray(Charsets.UTF_8)
    private val loadTimeout = Runnable { if (!ready) fail() }

    init {
        setBackgroundColor(Color.TRANSPARENT)
        isVerticalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        settings.apply {
            javaScriptEnabled = true // Only the packaged KaTeX scripts can execute.
            allowFileAccess = false
            allowContentAccess = false
            domStorageEnabled = false
            setSupportZoom(false)
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                val url = request.url
                if (request.method != "GET" || url.scheme != "https" || url.encodedAuthority != assetHost ||
                    url.encodedQuery != null || url.encodedFragment != null ||
                    url.encodedPath?.startsWith(assetPrefix) != true) return blocked()
                // Serve the main document directly over the same local HTTPS origin as its assets.
                if (request.isForMainFrame) {
                    return if (url.encodedPath == answerPath) {
                        WebResourceResponse("text/html", "UTF-8", ByteArrayInputStream(answerBytes))
                    } else blocked()
                }
                val path = url.encodedPath.orEmpty().removePrefix(assetPrefix)
                val type = when {
                    path == "katex/katex.min.js" || path == "answer.js" -> "application/javascript"
                    path == "katex/katex.min.css" || path == "answer.css" -> "text/css"
                    mathFont.matches(path) -> "font/woff2"
                    else -> return blocked()
                }
                return try {
                    WebResourceResponse(type, if (type == "font/woff2") null else "UTF-8",
                        context.assets.open("math/$path"))
                } catch (_: IOException) {
                    blocked()
                }
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (url != answerUrl || failed) return
                loaded = true
                measurePage()
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) fail()
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (request.isForMainFrame) fail()
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                fail()
                return true
            }
        }
        postDelayed(loadTimeout, 5_000)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != oldw && w > 0) measurePage()
    }

    fun measurePage() {
        if (!loaded || released || failed || width == 0) return
        val id = ++measurement
        sampleHeight(id)
    }

    private fun sampleHeight(id: Int) {
        if (released || failed || id != measurement) return
        evaluateJavascript(
            "document.body?.dataset.mathReady === 'true' ? document.body.getBoundingClientRect().height : 0"
        ) { value ->
            if (released || failed || id != measurement) return@evaluateJavascript
            val measured = value?.toDoubleOrNull()
            if (measured != null && measured.isFinite() && measured > 0) {
                ready = true
                removeCallbacks(loadTimeout)
                onHeight(ceil(measured).toInt() + 1)
            } else if (!ready) {
                postDelayed({ sampleHeight(id) }, 150)
            }
        }
    }

    private fun fail() {
        if (released || failed) return
        failed = true
        removeCallbacks(loadTimeout)
        onFailure()
    }

    fun release() {
        released = true
        removeCallbacks(loadTimeout)
        stopLoading()
        destroy()
    }

    private fun blocked() = WebResourceResponse("text/plain", "UTF-8", 403, "Blocked",
        emptyMap(), ByteArrayInputStream(ByteArray(0)))
}
