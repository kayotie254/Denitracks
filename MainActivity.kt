package com.denitrack.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private val SMS_PERMISSION_CODE = 101

    private val ledgerUpdateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            webView.evaluateJavascript("if(window.reloadFromNative){ window.reloadFromNative(); }", null)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        webView = WebView(this)
        setContentView(webView)

        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.webViewClient = WebViewClient()
        webView.addJavascriptInterface(AndroidBridge(this), "AndroidNative")

        webView.loadUrl("file:///android_asset/index.html")
        requestSmsPermissions()
    }

    private fun requestSmsPermissions() {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECEIVE_SMS) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECEIVE_SMS)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.READ_SMS)
        }
        if (needed.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toTypedArray(), SMS_PERMISSION_CODE)
        }
    }

    override fun onResume() {
        super.onResume()
        val filter = IntentFilter("com.denitrack.app.LEDGER_UPDATED")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(ledgerUpdateReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(ledgerUpdateReceiver, filter)
        }
    }

    override fun onPause() {
        super.onPause()
        unregisterReceiver(ledgerUpdateReceiver)
    }

    class AndroidBridge(private val context: Context) {
        @JavascriptInterface
        fun getClientsJson(): String {
            val prefs = context.getSharedPreferences("DeniTrackPrefs", Context.MODE_PRIVATE)
            return prefs.getString("clients_json", "[]") ?: "[]"
        }

        @JavascriptInterface
        fun saveClientsJson(json: String) {
            val prefs = context.getSharedPreferences("DeniTrackPrefs", Context.MODE_PRIVATE)
            prefs.edit().putString("clients_json", json).apply()
        }

        @JavascriptInterface
        fun parseSms(rawSms: String): String {
            return MpesaSmsReceiver.parseAndApplyPayment(context, rawSms)
        }
    }
}
