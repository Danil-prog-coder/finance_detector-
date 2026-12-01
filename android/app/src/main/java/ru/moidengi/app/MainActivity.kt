package ru.moidengi.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject

/** Окно приложения: сайт «Мои деньги» + мост MDAndroid для сообщений банков. */
class MainActivity : Activity() {

    companion object {
        const val APP_URL = "https://danil-prog-coder.github.io/finance_detector-/"
        private val APP_HOST: String = Uri.parse(APP_URL).host!!
        private const val REQ_SMS = 1
    }

    private lateinit var web: WebView

    @Volatile
    private var pageHost: String? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        web = WebView(this)
        setContentView(web)

        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            cacheMode = if (online()) WebSettings.LOAD_DEFAULT else WebSettings.LOAD_CACHE_ELSE_NETWORK
        }
        web.addJavascriptInterface(Bridge(), "MDAndroid")
        web.webChromeClient = WebChromeClient()
        web.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                pageHost = url?.let { Uri.parse(it).host }
            }

            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                val host = req.url.host ?: return false
                if (host == APP_HOST) return false
                // Внешние ссылки — в браузер, приложение остаётся на своём сайте
                return try {
                    startActivity(Intent(Intent.ACTION_VIEW, req.url)); true
                } catch (_: Exception) {
                    true
                }
            }
        }

        if (state != null) web.restoreState(state) else web.loadUrl(APP_URL)
        firstRunSetup()
    }

    private fun online(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return true
        return cm.activeNetwork != null
    }

    private fun notifAccessEnabled(): Boolean {
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        val me = ComponentName(this, BankNotificationService::class.java)
        return flat.split(":").any { ComponentName.unflattenFromString(it) == me }
    }

    private fun openNotifSettings() {
        try {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    private fun askSms() {
        if (!MsgStore.hasSmsPermission(this)) requestPermissions(arrayOf(Manifest.permission.READ_SMS), REQ_SMS)
    }

    /** При первом запуске: разрешение на СМС, затем доступ к уведомлениям. */
    private fun firstRunSetup() {
        val p = getSharedPreferences("md", MODE_PRIVATE)
        if (p.getBoolean("setupShown", false)) return
        p.edit().putBoolean("setupShown", true).apply()
        AlertDialog.Builder(this)
            .setTitle("Траты из сообщений банков")
            .setMessage(
                "Приложение само добавляет траты из СМС и уведомлений Сбера, Яндекс Банка и МТС Банка.\n\n" +
                    "Для этого нужны два разрешения: читать СМС и видеть уведомления. " +
                    "Коды подтверждения никуда не передаются, сообщения не от банков не читаются."
            )
            .setPositiveButton("Разрешить") { _, _ -> askSms() }
            .setNegativeButton("Позже", null)
            .show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (requestCode != REQ_SMS) return
        if (!notifAccessEnabled()) {
            AlertDialog.Builder(this)
                .setTitle("Уведомления банков")
                .setMessage("Чтобы ловить push банковских приложений, включите «Мои деньги» в списке доступа к уведомлениям.")
                .setPositiveButton("Открыть настройки") { _, _ -> openNotifSettings() }
                .setNegativeButton("Позже", null)
                .show()
        }
        refreshPage()
    }

    private fun refreshPage() {
        web.evaluateJavascript("window.mdPull&&window.mdPull();window.mdRefresh&&window.mdRefresh()", null)
    }

    override fun onResume() {
        super.onResume()
        web.onResume()
        refreshPage()
    }

    override fun onPause() {
        web.onPause()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        web.evaluateJavascript("window.mdBack?window.mdBack():false") { r ->
            if (r != "true") {
                if (web.canGoBack()) web.goBack() else finish()
            }
        }
    }

    /** Мост для страницы. Отвечает только своему сайту. */
    inner class Bridge {
        private fun trusted() = pageHost == APP_HOST

        @JavascriptInterface
        fun pending(): String = if (trusted()) MsgStore.pending(this@MainActivity) else ""

        @JavascriptInterface
        fun ack() {
            if (trusted()) MsgStore.ack(this@MainActivity)
        }

        @JavascriptInterface
        fun status(): String {
            if (!trusted()) return "{}"
            return JSONObject()
                .put("sms", MsgStore.hasSmsPermission(this@MainActivity))
                .put("notif", notifAccessEnabled())
                .toString()
        }

        @JavascriptInterface
        fun requestSms() {
            if (!trusted()) return
            runOnUiThread {
                if (!MsgStore.hasSmsPermission(this@MainActivity) &&
                    !shouldShowRequestPermissionRationale(Manifest.permission.READ_SMS) &&
                    getSharedPreferences("md", MODE_PRIVATE).getBoolean("smsAsked", false)
                ) {
                    // Android больше не показывает запрос — ведём в настройки приложения
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                } else {
                    getSharedPreferences("md", MODE_PRIVATE).edit().putBoolean("smsAsked", true).apply()
                    askSms()
                }
            }
        }

        @JavascriptInterface
        fun openNotifAccess() {
            if (trusted()) runOnUiThread { openNotifSettings() }
        }
    }
}
