package com.pos.sunmi.base44

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.view.View
import android.view.WindowManager
import android.webkit.*
import com.sunmi.peripheral.printer.InnerPrinterCallback
import com.sunmi.peripheral.printer.InnerPrinterManager
import com.sunmi.peripheral.printer.SunmiPrinterService
import org.json.JSONObject

class MainActivity : Activity() {
    private lateinit var webView: WebView
    private var printerService: SunmiPrinterService? = null
    private var filePathCallback: ValueCallback<Array<Uri>>? = null

    // REMPLACEZ L'ADRESSE CI-DESSOUS PAR L'URL DE VOTRE APPLICATION BASE44 :
    private val APP_URL = "https://club-tcrocroi-copy-2edcee06.base44.app"

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 1. Garder l'écran allumé et masquer les barres Android
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        activerModePleinEcran()

        // 2. Connexion au service matériel Sunmi V3 Mix (Imprimante + Tiroir RJ12)
        InnerPrinterManager.getInstance().bindService(this, object : InnerPrinterCallback() {
            override fun onConnected(service: SunmiPrinterService?) {
                printerService = service
            }
            override fun onDisconnected() {
                printerService = null
            }
        })

        webView = WebView(this)
        setContentView(webView)

        // 3. Sauvegarde persistante de la connexion utilisateur (Cookies + Storage)
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, true)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            allowFileAccess = true
            allowContentAccess = true
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            cacheMode = WebSettings.LOAD_DEFAULT
            mediaPlaybackRequiresUserGesture = false
            setSupportZoom(false)
            builtInZoomControls = false
        }

        // 4. Gestion des téléchargements (exports PDF/CSV)
        webView.setDownloadListener { url, _, _, _, _ ->
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }

        // 5. Gestion de l'import d'images/logos depuis Base44
        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                view: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                this@MainActivity.filePathCallback?.onReceiveValue(null)
                this@MainActivity.filePathCallback = filePathCallback
                val intent = fileChooserParams?.createIntent() ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }
                startActivityForResult(intent, 1001)
                return true
            }
        }

        // 6. Navigation interne et écran propre en cas de coupure Internet
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return false
                return if (url.startsWith("http://") || url.startsWith("https://")) {
                    false
                } else {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    } catch (e: Exception) { }
                    true
                }
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request?.isForMainFrame == true) {
                    val htmlErreur = """
                        <html><body style="font-family:sans-serif;text-align:center;padding-top:20%;background:#f8fafc;">
                        <h2>Connexion Internet interrompue</h2>
                        <p>Vérifiez le Wi-Fi ou la 4G de la tablette Sunmi.</p>
                        <button onclick="window.location.href='$APP_URL'" style="padding:15px 30px;font-size:18px;background:#0f172a;color:white;border:none;border-radius:8px;">Réessayer</button>
                        </body></html>
                    """.trimIndent()
                    view?.loadDataWithBaseURL(null, htmlErreur, "text/html", "UTF-8", null)
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                cookieManager.flush()
            }
        }

        // 7. Pont JavaScript natif accessible dans Base44 via window.SunmiNative
        webView.addJavascriptInterface(object {
            @JavascriptInterface
            fun openCashDrawer() {
                printerService?.openDrawer(null)
            }

            @JavascriptInterface
            fun printFormattedReceipt(jsonData: String) {
                val service = printerService ?: return
                try {
                    val data = JSONObject(jsonData)

                    val logoBase64 = data.optString("logoBase64", "")
                    if (logoBase64.isNotEmpty()) {
                        val bytes = Base64.decode(logoBase64.substringAfter(","), Base64.DEFAULT)
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let {
                            service.setAlignment(1, null)
                            service.printBitmap(it, null)
                            service.lineWrap(1, null)
                        }
                    }

                    service.setAlignment(1, null)
                    service.setFontSize(32f, null)
                    service.printText(data.optString("shopName", "MA BOUTIQUE") + "\n", null)

                    service.setFontSize(22f, null)
                    data.optString("headerInfo", "").takeIf { it.isNotEmpty() }?.let {
                        service.printText("$it\n", null)
                    }
                    service.printText("--------------------------------\n", null)

                    service.setAlignment(0, null)
                    service.setFontSize(24f, null)
                    data.optJSONArray("items")?.let { items ->
                        for (i in 0 until items.length()) {
                            val item = items.getJSONObject(i)
                            service.printText("${item.optInt("qty", 1)}x ${item.optString("name")} : ${item.optString("price")} EUR\n", null)
                        }
                    }
                    service.printText("--------------------------------\n", null)

                    service.setAlignment(2, null)
                    service.setFontSize(30f, null)
                    service.printText("TOTAL : ${data.optString("total")} EUR\n\n", null)

                    service.setAlignment(1, null)
                    service.setFontSize(22f, null)
                    service.printText(data.optString("footer", "Merci de votre visite !") + "\n", null)

                    service.lineWrap(3, null)
                    service.cutPaper(null)
                    if (data.optBoolean("openDrawer", true)) {
                        service.openDrawer(null)
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }, "SunmiNative")

        webView.loadUrl(APP_URL)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == 1001) {
            val result = if (resultCode == RESULT_OK && data?.data != null) arrayOf(data.data!!) else null
            filePathCallback?.onReceiveValue(result)
            filePathCallback = null
        }
    }

    override fun onBackPressed() {
        if (webView.canGoBack()) {
            webView.goBack()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) activerModePleinEcran()
    }

    private fun activerModePleinEcran() {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_FULLSCREEN
        )
    }
}

