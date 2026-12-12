package com.aidj.ytm.ui.auth

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import com.aidj.ytm.ui.theme.YtmColors

private const val YTM_LOGIN_URL =
    "https://accounts.google.com/ServiceLogin?continue=https%3A%2F%2Fmusic.youtube.com%2F"
private const val YTM_ORIGIN = "https://music.youtube.com"

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun YtmLoginWebViewScreen(
    onCookiesCaptured: (cookieHeader: String) -> Unit,
    onDismiss: () -> Unit,
) {
    Scaffold(
        containerColor = YtmColors.Background,
        topBar = {
            TopAppBar(
                title = { Text("Sign in to YouTube Music") },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = YtmColors.Surface,
                    titleContentColor = Color.White,
                    navigationIconContentColor = Color.White,
                ),
                navigationIcon = {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    WebView(context).apply {
                        val cookieManager = CookieManager.getInstance()
                        cookieManager.setAcceptCookie(true)
                        cookieManager.setAcceptThirdPartyCookies(this, true)

                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.userAgentString =
                            settings.userAgentString.replace("; wv", "")

                        webViewClient = object : WebViewClient() {
                            private var captured = false

                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?,
                            ): Boolean = false

                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                if (captured || url == null) return
                                if (url.startsWith(YTM_ORIGIN)) {
                                    cookieManager.flush()
                                    val cookieHeader = cookieManager.getCookie(YTM_ORIGIN).orEmpty()
                                    if (cookieHeader.contains("SAPISID=")) {
                                        captured = true
                                        onCookiesCaptured(cookieHeader)
                                    }
                                }
                            }
                        }
                        loadUrl(YTM_LOGIN_URL)
                    }
                },
            )
        }
    }
}
