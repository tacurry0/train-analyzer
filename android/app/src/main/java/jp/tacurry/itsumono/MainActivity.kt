package jp.tacurry.itsumono

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout

class MainActivity : Activity() {
    private lateinit var webView: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(24, 16, 24, 16)
            setBackgroundColor(0xFF10483E.toInt())
        }
        val settings = Button(this).apply {
            text = "ウィジェットの経路"
            setOnClickListener { showRouteSettings() }
        }
        val reload = Button(this).apply {
            text = "更新"
            setOnClickListener {
                webView.reload()
                TrainWidgetProvider.refreshAll(this@MainActivity)
            }
        }
        bar.addView(settings)
        bar.addView(reload)

        webView = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
            this.settings.javaScriptEnabled = true
            this.settings.domStorageEnabled = true
            webViewClient = WebViewClient()
            webChromeClient = WebChromeClient()
            loadUrl(Prefs.SITE)
        }
        root.addView(bar)
        root.addView(webView)
        setContentView(root)
        TrainWidgetProvider.refreshAll(this)
    }

    private fun showRouteSettings() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val origin = EditText(this).apply {
            hint = "乗車駅"
            setText(Prefs.origin(this@MainActivity))
        }
        val destination = EditText(this).apply {
            hint = "降車駅"
            setText(Prefs.destination(this@MainActivity))
        }
        layout.addView(origin)
        layout.addView(destination)
        AlertDialog.Builder(this)
            .setTitle("ウィジェットの経路")
            .setView(layout)
            .setPositiveButton("保存") { _, _ ->
                val a = origin.text.toString().trim()
                val b = destination.text.toString().trim()
                if (a.isNotEmpty() && b.isNotEmpty()) {
                    Prefs.save(this, a, b)
                    TrainWidgetProvider.refreshAll(this)
                }
            }
            .setNegativeButton("キャンセル", null)
            .show()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }
}
