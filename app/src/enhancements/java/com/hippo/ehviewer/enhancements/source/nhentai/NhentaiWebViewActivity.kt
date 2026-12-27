package com.hippo.ehviewer.enhancements.source.nhentai

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.ProgressBar
import androidx.appcompat.widget.Toolbar
import com.hippo.ehviewer.R
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.enhancements.EnhancementSettings
import com.hippo.ehviewer.ui.EhActivity

/**
 * Visible WebView screen allowing the user to directly complete any Cloudflare verification
 * required by nhentai.net, then sync cookies + User-Agent back to [NhentaiClient].
 */
class NhentaiWebViewActivity : EhActivity() {

    private lateinit var webView: WebView
    private lateinit var progressBar: ProgressBar

    override fun getThemeResId(theme: Int): Int = when (theme) {
        Settings.THEME_DARK -> R.style.AppTheme_Main_Dark
        Settings.THEME_BLACK -> R.style.AppTheme_Main_Black
        else -> R.style.AppTheme_Main
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.enh_activity_nhentai_webview)

        val toolbar = findViewById<Toolbar>(R.id.enh_nh_wv_toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = getString(R.string.enh_nhentai_webview_title)
        toolbar.setNavigationOnClickListener { finish() }

        progressBar = findViewById(R.id.enh_nh_wv_progress)
        webView = findViewById(R.id.enh_nh_wv_webview)
        val doneButton = findViewById<Button>(R.id.enh_nh_wv_done)

        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, true)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
        }
        // Persist exact WebView User-Agent so OkHttp sends the identical header alongside cf_clearance
        EnhancementSettings.setNhentaiUserAgent(this, webView.settings.userAgentString)

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                progressBar.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
                progressBar.progress = newProgress
            }
        }
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                return false
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                CookieManager.getInstance().flush()
            }
        }

        doneButton.setOnClickListener {
            CookieManager.getInstance().flush()
            EnhancementSettings.setNhentaiUserAgent(this, webView.settings.userAgentString)
            setResult(Activity.RESULT_OK)
            finish()
        }

        val targetUrl = intent.getStringExtra(EXTRA_URL)?.takeIf { it.isNotBlank() }
            ?: "${NhentaiParser.BASE_URL}/"
        webView.loadUrl(targetUrl)
    }

    override fun onDestroy() {
        CookieManager.getInstance().flush()
        webView.stopLoading()
        webView.destroy()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_URL = "extra_url"

        fun createIntent(context: Context, url: String = "${NhentaiParser.BASE_URL}/"): Intent =
            Intent(context, NhentaiWebViewActivity::class.java).putExtra(EXTRA_URL, url)
    }
}
