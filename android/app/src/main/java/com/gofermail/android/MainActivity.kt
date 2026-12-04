package com.gofermail.android

import android.Manifest
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    private lateinit var content: FrameLayout
    private var server: Server? = null
    private var webView: WebView? = null
    private var deviceSettingsDialog: AlertDialog? = null
    private var serverDialog: AlertDialog? = null
    private var filePicker: ValueCallback<Array<Uri>>? = null
    private var failedPage: String? = null
    private var recoveringServer = false
    private val webBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            webView?.goBack()
        }
    }
    private val chooseFiles = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        filePicker?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data))
        filePicker = null
    }
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) enableNotifications() else showMessage(R.string.push_permission)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        content = FrameLayout(this)
        ViewCompat.setOnApplyWindowInsetsListener(content) { view, insets ->
            val safe = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.ime()
            )
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            WindowInsetsCompat.CONSUMED
        }
        setContentView(content)
        onBackPressedDispatcher.addCallback(this, webBack)
        server = getSharedPreferences("app", MODE_PRIVATE).getString("server", null)
            ?.let(Server::fromInput)
        if (server == null) {
            showServerDialog()
        } else {
            openServer(server!!, savedInstanceState)
            openDeviceSettingsFromIntent()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        webView?.saveState(outState)
        super.onSaveInstanceState(outState)
    }

    override fun onPause() {
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onDestroy() {
        deviceSettingsDialog?.dismiss()
        serverDialog?.dismiss()
        filePicker?.onReceiveValue(null)
        disposeWebView()
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openDeviceSettingsFromIntent()
        notificationPage()?.let { webView?.loadUrl(it) }
    }

    private fun openDeviceSettingsFromIntent() {
        if (intent.action != OPEN_DEVICE_SETTINGS) return
        intent.action = null
        if (server != null) showDeviceSettings()
    }

    private fun showDeviceSettings() {
        if (isFinishing || isDestroyed || recoveringServer ||
            deviceSettingsDialog?.isShowing == true || serverDialog?.isShowing == true) return
        val options = listOf(
            R.string.notifications to { showNotificationDialog() },
            R.string.server_change to { showServerDialog() },
            R.string.reload to { failedPage?.let { webView?.loadUrl(it) } ?: webView?.reload() }
        )
        deviceSettingsDialog = AlertDialog.Builder(this)
            .setTitle(R.string.device_settings)
            .setItems(options.map { getText(it.first) }.toTypedArray()) { dialog, index ->
                dialog.dismiss()
                options[index].second()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    @Suppress("SetJavaScriptEnabled")
    private fun openServer(selected: Server, state: Bundle? = null) {
        disposeWebView()
        server = selected
        failedPage = null
        val web = WebView(this)
        webView = web
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, false)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_AUTHENTICATION)) {
            WebSettingsCompat.setWebAuthenticationSupport(
                web.settings, WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_FOR_APP
            )
        }
        val settingsScript = installDeviceSettings(web, selected)
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (selected.page(request.url.toString()) != null) return false
                if (request.isForMainFrame && request.hasGesture() && !request.isRedirect && request.url.scheme in listOf("https", "http", "mailto", "tel")) {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, request.url))
                    } catch (_: ActivityNotFoundException) {
                        showMessage(R.string.cannot_open_link)
                    }
                } else if (request.isForMainFrame) {
                    showMessage(R.string.external_sign_in)
                }
                return true
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                if (selected.page(url) == null) {
                    view.stopLoading()
                    showMessage(R.string.external_sign_in)
                    return
                }
                failedPage = null
                PushSubscriptions.checkSession(applicationContext, selected)
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                webBack.isEnabled = view.canGoBack()
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (selected.page(url) != null) {
                    settingsScript?.let { view.evaluateJavascript(it, null) }
                    CookieManager.getInstance().flush()
                    PushSubscriptions.checkSession(applicationContext, selected)
                }
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) {
                    failedPage = selected.page(request.url.toString())?.toString()
                    showMessage(R.string.cannot_load_server)
                    showDeviceSettings()
                }
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams
            ): Boolean {
                filePicker?.onReceiveValue(null)
                filePicker = callback
                return try {
                    chooseFiles.launch(params.createIntent())
                    true
                } catch (_: ActivityNotFoundException) {
                    filePicker = null
                    showMessage(R.string.cannot_open_link)
                    false
                }
            }
        }
        val notification = notificationPage()
        content.addView(web, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        if (notification != null) web.loadUrl(notification)
        else if (state == null || web.restoreState(state) == null) web.loadUrl(selected.origin.toString())
    }

    private fun installDeviceSettings(web: WebView, selected: Server): String? {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return null
        WebViewCompat.addWebMessageListener(web, "GoferAndroidSettings", setOf(selected.origin.toString())) {
                view, message, origin, mainFrame, _ ->
            if (view === webView && mainFrame && selected.page(origin.toString()) != null &&
                message.type == WebMessageCompat.TYPE_STRING && message.data == "open") {
                showDeviceSettings()
            }
        }
        val script = resources.openRawResource(R.raw.device_settings).bufferedReader().use { it.readText() }
        val label = JSONObject.quote(getString(R.string.device_settings))
        return "($script)($label)"
    }

    private fun disposeWebView() {
        webView?.let {
            (it.parent as? ViewGroup)?.removeView(it)
            it.destroy()
        }
        webView = null
        webBack.isEnabled = false
    }

    private fun notificationPage(): String? {
        val push = intent
        if (push.action != GoferPushService.OPEN_NOTIFICATION) return null
        push.action = null
        val selected = server ?: return null
        if (!PushSubscriptions.isCurrent(this, selected, push.getStringExtra("instance"))) return null
        return push.getStringExtra("page")?.let(selected::page)?.toString()
    }

    private fun showServerDialog() {
        if (recoveringServer || serverDialog?.isShowing == true) return
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine()
            setHint(R.string.server_hint)
            setText(server?.origin?.toString())
        }
        val margin = (24 * resources.displayMetrics.density).toInt()
        val panel = FrameLayout(this).apply {
            setPadding(margin, 0, margin, 0)
            addView(input)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.server_address)
            .setView(panel)
            .setPositiveButton(R.string.connect, null)
            .setNegativeButton(android.R.string.cancel) { _, _ -> if (server == null) finish() }
            .setOnCancelListener { if (server == null) finish() }
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val selected = Server.fromInput(input.text.toString())
                if (selected == null) {
                    input.error = getString(R.string.server_invalid)
                } else {
                    dialog.dismiss()
                    changeServer(selected)
                }
            }
        }
        serverDialog = dialog
        dialog.show()
    }

    private fun changeServer(selected: Server) {
        val previous = server
        if (previous == null || previous.origin == selected.origin) {
            saveServer(selected)
            return
        }
        recoveringServer = true
        PushSubscriptions.disable(applicationContext, previous) {
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                disposeWebView()
                CookieManager.getInstance().removeAllCookies {
                    CookieManager.getInstance().flush()
                    recoveringServer = false
                    saveServer(selected)
                }
            }
        }
    }

    private fun saveServer(selected: Server) {
        getSharedPreferences("app", MODE_PRIVATE).edit().putString("server", selected.origin.toString()).apply()
        openServer(selected)
    }

    private fun showNotificationDialog() {
        val selected = server ?: return
        val status = PushSubscriptions.status(this, selected)
        val dialog = AlertDialog.Builder(this).setTitle(R.string.notifications)
            .setMessage(status)
            .setNegativeButton(android.R.string.cancel, null)
        if (status == R.string.push_ready) {
            dialog.setPositiveButton(R.string.push_test) { _, _ ->
                PushSubscriptions.test(applicationContext, selected) { showMessage(it) }
            }
        } else {
            dialog.setPositiveButton(R.string.push_enable) { _, _ -> requestNotifications() }
        }
        if (PushSubscriptions.hasRegistration(this)) {
            dialog.setNeutralButton(R.string.push_disable) { _, _ ->
                PushSubscriptions.disable(applicationContext, selected)
            }
        }
        dialog.show()
    }

    private fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= 33) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        else enableNotifications()
    }

    private fun enableNotifications() {
        val selected = server ?: return
        if (!GoferPushService.notificationsAllowed(this)) {
            showMessage(R.string.push_permission)
            return
        }
        PushSubscriptions.enable(this, selected) { showMessage(it) }
    }

    private fun showMessage(message: Int) {
        runOnUiThread {
            if (!isDestroyed) Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        private const val OPEN_DEVICE_SETTINGS = "com.gofermail.android.OPEN_DEVICE_SETTINGS"
    }
}
