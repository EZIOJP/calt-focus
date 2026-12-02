package com.calt.focus.ui.screens

import android.graphics.Color as AndroidColor
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.calt.focus.ui.theme.FocusLine
import com.calt.focus.ui.theme.LimeAccent
import com.calt.focus.ui.theme.MutedText
import com.calt.focus.ui.theme.PaperNote
import org.json.JSONObject
import java.io.ByteArrayInputStream

/**
 * Renders a Mermaid diagram (flowchart, sequence, graph, state, class, ER, gantt, pie...) offline.
 * Mermaid runs in a WebView using the bundled assets/mermaid/mermaid.min.js. The WebView cannot
 * reach the network, and Mermaid runs in strict security mode. Height fits the diagram.
 */
@Composable
fun MermaidDiagram(source: String, isLight: Boolean = false, modifier: Modifier = Modifier) {
    var heightDp by remember(source) { mutableIntStateOf(140) }
    Column(modifier = modifier.fillMaxWidth()) {
        androidx.compose.runtime.key(source, isLight) {
            AndroidView(
                modifier = Modifier.fillMaxWidth().height(heightDp.dp),
                factory = { ctx ->
                    WebView(ctx).apply {
                        setBackgroundColor(AndroidColor.TRANSPARENT)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = false
                        settings.allowFileAccess = true
                        settings.allowContentAccess = false
                        settings.setSupportZoom(true)
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        settings.loadWithOverviewMode = false
                        settings.useWideViewPort = true
                        isVerticalScrollBarEnabled = false
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true

                            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                                val scheme = request?.url?.scheme.orEmpty()
                                // Only the bundled local files load. Anything over the network is blocked.
                                return if (scheme == "http" || scheme == "https") {
                                    WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                                } else {
                                    null
                                }
                            }
                        }
                        addJavascriptInterface(
                            HeightBridge { h ->
                                Handler(Looper.getMainLooper()).post {
                                    heightDp = h.coerceIn(80, 900)
                                }
                            },
                            "CaltMermaid",
                        )
                        loadDataWithBaseURL(
                            "file:///android_asset/",
                            buildHtml(source, isLight),
                            "text/html",
                            "utf-8",
                            null,
                        )
                    }
                },
                onRelease = { it.destroy() },
            )
        }
    }
}

/** Shows a mermaid code block: the diagram by default, with a toggle to view the source. */
@Composable
fun MermaidCodeBlock(code: String, style: ReaderStyle = ReaderStyle()) {
    var showSource by remember(code) { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .background(style.codeBg, RoundedCornerShape(12.dp))
            .border(1.dp, style.borderBase, RoundedCornerShape(12.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "DIAGRAM · MERMAID",
                color = style.accentColor,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                if (showSource) "Show diagram" else "Show source",
                color = style.mutedColor,
                fontSize = 11.sp,
                modifier = Modifier.clickable { showSource = !showSource }.padding(4.dp),
            )
        }
        if (showSource) {
            Text(
                code,
                color = style.textColor.copy(alpha = 0.92f),
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
            )
        } else {
            MermaidDiagram(code, isLight = style.isLight)
        }
    }
}

private class HeightBridge(private val onHeight: (Int) -> Unit) {
    @JavascriptInterface
    fun height(h: Int) {
        onHeight(h)
    }
}

private fun buildHtml(source: String, isLight: Boolean): String {
    // JSON-quote the diagram so any characters in it stay inside a JS string literal.
    val js = JSONObject.quote(source).replace("<", "\\u003c")
    val mermaidTheme = if (isLight) "default" else "dark"
    val bodyColor = if (isLight) "#1F2937" else "#F3F4F6"
    return """
        <!doctype html>
        <html>
        <head>
        <meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=4, user-scalable=yes">
        <style>
          html, body { margin: 0; padding: 0; background: transparent; color: $bodyColor; font-family: sans-serif; }
          #wrap { padding: 6px 0; display: flex; justify-content: center; }
          svg { max-width: 100%; height: auto; }
          .err { color: #F87171; font-size: 12px; white-space: pre-wrap; font-family: monospace; padding: 4px; }
        </style>
        <script src="mermaid/mermaid.min.js"></script>
        </head>
        <body>
        <div id="wrap"></div>
        <script>
          function report() {
            CaltMermaid.height(Math.ceil(document.body.scrollHeight) + 12);
          }
          (async function () {
            var src = $js;
            try {
              mermaid.initialize({
                startOnLoad: false,
                securityLevel: 'strict',
                theme: '$mermaidTheme',
                flowchart: { useMaxWidth: true, htmlLabels: true },
              });
              var out = await mermaid.render('calt-mermaid-' + Date.now(), src);
              document.getElementById('wrap').innerHTML = out.svg;
            } catch (e) {
              var msg = String((e && e.message) || e).replace(/</g, '&lt;');
              document.getElementById('wrap').innerHTML = '<div class="err">Mermaid could not draw this diagram:\n' + msg + '</div>';
            }
            report();
          })();
        </script>
        </body>
        </html>
    """.trimIndent()
}
