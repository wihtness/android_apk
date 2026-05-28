package com.guupiao.huataitradeassistant

import android.annotation.SuppressLint
import android.os.Bundle
import android.webkit.WebChromeClient
import androidx.appcompat.app.AppCompatActivity
import com.guupiao.huataitradeassistant.bridge.TradeJsBridge
import com.guupiao.huataitradeassistant.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.tradeWebView.settings.javaScriptEnabled = true
        binding.tradeWebView.settings.domStorageEnabled = true
        binding.tradeWebView.settings.allowFileAccess = true
        binding.tradeWebView.settings.allowContentAccess = true
        binding.tradeWebView.webChromeClient = WebChromeClient()
        binding.tradeWebView.addJavascriptInterface(TradeJsBridge(this), "TradeBridge")
        binding.tradeWebView.loadUrl("file:///android_asset/index.html")
    }
}
