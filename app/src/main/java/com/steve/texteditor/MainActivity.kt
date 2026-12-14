package com.steve.texteditor

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream

/**
 * 스티브 에디터 — assets/index.html 을 그대로 담는 WebView 껍데기.
 *
 *  - 다른 앱에서 "공유"(ACTION_SEND) · "다른 앱으로 열기"(ACTION_VIEW) 로 들어온
 *    텍스트를 읽어 window.__openExternalFile(name, content) 로 에디터에 넘긴다.
 *  - 에디터의 저장은 blob: 다운로드 대신 AndroidBridge.saveFile() 로 받아
 *    ACTION_CREATE_DOCUMENT(네이티브 저장 대화상자)로 저장한다.
 */
class MainActivity : ComponentActivity() {

    companion object {
        private const val TAG = "SteveEditor"
        private const val PAGE_URL = "file:///android_asset/index.html"
        private const val JS_BRIDGE_NAME = "AndroidBridge"

        /** 공유/열기로 받는 텍스트의 최대 크기(8MB). 넘으면 읽지 않고 안내한다. */
        private const val MAX_TEXT_BYTES = 8 * 1024 * 1024
        private const val DEFAULT_SHARED_NAME = "shared.txt"

        /** 에디터 안에서 열린 모달/메뉴/찾기 바를 먼저 닫게 한다. 닫을 것이 없으면 'false'. */
        private const val BACK_JS =
            "(function(){try{if(!window.__handleBack){return 'false';}" +
                "return window.__handleBack()?'true':'false';}catch(e){return 'false';}})()"
    }

    private lateinit var webView: WebView
    private val mainHandler = Handler(Looper.getMainLooper())

    /** index.html 의 load(자바스크립트 boot) 가 끝났는지. */
    private var pageLoaded = false

    /** 아직 에디터에 넘기지 못한 공유/열기 파일. */
    private var pendingFile: PendingFile? = null

    /** 네이티브 저장 대화상자가 열려 있는 동안 보관하는 내용. */
    private var pendingSaveName: String? = null
    private var pendingSaveText: String? = null

    /** <input type="file"> 의 onShowFileChooser 콜백. */
    private var pendingFilePathCallback: ValueCallback<Array<Uri>>? = null

    private data class PendingFile(val name: String, val content: String)

    /** <input type="file"> → 시스템 파일 선택기. */
    private val fileChooserLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val callback = pendingFilePathCallback
            pendingFilePathCallback = null
            if (callback == null) {
                return@registerForActivityResult
            }
            val uri: Uri? = result.data?.data
            if (result.resultCode == Activity.RESULT_OK && uri != null) {
                callback.onReceiveValue(arrayOf(uri))
            } else {
                callback.onReceiveValue(null)
            }
        }

    /** AndroidBridge.saveFile() → ACTION_CREATE_DOCUMENT 저장 대화상자 결과. */
    private val saveDocumentLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val text = pendingSaveText
            val name = pendingSaveName
            pendingSaveText = null
            pendingSaveName = null

            val target: Uri? = result.data?.data
            if (result.resultCode != Activity.RESULT_OK || target == null || text == null) {
                toast("저장을 취소했습니다")
                return@registerForActivityResult
            }
            try {
                val stream: OutputStream = contentResolver.openOutputStream(target, "wt")
                    ?: throw IllegalStateException("이 위치에는 저장할 수 없습니다")
                stream.use { out ->
                    out.write(text.toByteArray(Charsets.UTF_8))
                    out.flush()
                }
                toast("저장했습니다: ${name ?: "파일"}")
            } catch (t: Throwable) {
                Log.w(TAG, "save failed: $target", t)
                toast("저장하지 못했습니다: ${t.message ?: "알 수 없는 오류"}")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applySystemBarColors()
        webView = createWebView()
        setContentView(webView)
        webView.loadUrl(PAGE_URL)
        installBackHandler()
        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
    }

    override fun onPause() {
        webView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        if (this::webView.isInitialized) {
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.stopLoading()
            webView.loadUrl("about:blank")
            webView.clearHistory()
            webView.removeAllViews()
            webView.destroy()
        }
        super.onDestroy()
    }

    /* ================= WebView ================= */

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView {
        val view = WebView(this)
        view.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        view.setBackgroundColor(Color.TRANSPARENT)
        view.isVerticalScrollBarEnabled = false
        view.isHorizontalScrollBarEnabled = false
        view.overScrollMode = WebView.OVER_SCROLL_NEVER

        with(view.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true          // localStorage 에 문서·설정을 보관한다
            allowFileAccess = true            // file:///android_asset/index.html
            allowContentAccess = true
            databaseEnabled = true
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = false
            textZoom = 100
            javaScriptCanOpenWindowsAutomatically = false
            mediaPlaybackRequiresUserGesture = true
            cacheMode = WebSettings.LOAD_DEFAULT
        }

        view.addJavascriptInterface(AndroidBridge(), JS_BRIDGE_NAME)

        view.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                pageLoaded = true
                deliverPendingFile()
            }

            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val target = request?.url ?: return false
                // 에셋 페이지 자체는 그대로 둔다.
                if (target.scheme == "file" || target.scheme == "about") {
                    return false
                }
                openInOtherApp(target)
                return true
            }
        }

        view.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                // 이전 요청이 남아 있으면 취소 처리해야 WebView 가 멈추지 않는다.
                pendingFilePathCallback?.onReceiveValue(null)
                pendingFilePathCallback = filePathCallback
                if (filePathCallback == null) {
                    return false
                }

                val mimeTypes = fileChooserParams?.acceptTypes
                    ?.flatMap { it.split(',') }
                    ?.map { it.trim() }
                    ?.filter { it.isNotEmpty() && it != "*/*" }
                    .orEmpty()

                val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    if (mimeTypes.isNotEmpty()) {
                        putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes.toTypedArray())
                    }
                }

                return try {
                    fileChooserLauncher.launch(Intent.createChooser(intent, getString(R.string.pick_file)))
                    true
                } catch (e: ActivityNotFoundException) {
                    pendingFilePathCallback = null
                    toast("파일을 고를 앱을 찾지 못했습니다")
                    false
                }
            }
        }

        return view
    }

    /** 자바스크립트에서 부르는 네이티브 다리. */
    inner class AndroidBridge {
        /**
         * 에디터의 저장 버튼이 호출한다. WebView 의 blob: 다운로드가 막히는 대신
         * 안드로이드 저장 대화상자(ACTION_CREATE_DOCUMENT)를 띄운다.
         */
        @JavascriptInterface
        fun saveFile(filename: String?, content: String?) {
            val name = safeFileName(filename)
            val text = content ?: ""
            mainHandler.post { launchSaveDocument(name, text) }
        }
    }

    private fun launchSaveDocument(name: String, text: String) {
        if (isFinishing || isDestroyed) {
            return
        }
        if (pendingSaveText != null) {
            toast("저장 대화상자가 이미 열려 있습니다")
            return
        }
        pendingSaveName = name
        pendingSaveText = text

        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mimeTypeOf(name)
            putExtra(Intent.EXTRA_TITLE, name)
        }
        try {
            saveDocumentLauncher.launch(intent)
        } catch (e: ActivityNotFoundException) {
            pendingSaveName = null
            pendingSaveText = null
            toast("저장 대화상자를 열 수 없습니다")
        }
    }

    /* ================= 뒤로가기 ================= */

    private fun installBackHandler() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                webView.evaluateJavascript(BACK_JS) { result ->
                    val handled = result?.trim()?.trim('"') == "true"
                    if (!handled) {
                        finish()
                    }
                }
            }
        })
    }

    /* ================= 공유 / 열기 ================= */

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) {
            return
        }
        when (intent.action) {
            Intent.ACTION_VIEW -> {
                val uri = intent.data
                if (uri == null) {
                    toast("열 수 있는 파일이 없습니다")
                } else {
                    queueUri(uri, intent.type)
                }
            }

            Intent.ACTION_SEND -> {
                val stream = streamUriOf(intent)
                if (stream != null && queueUri(stream, intent.type)) {
                    return
                }
                val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
                if (sharedText != null) {
                    val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
                    queue(PendingFile(nameFromSubject(subject), sharedText))
                } else if (stream == null) {
                    toast("공유된 내용이 없습니다")
                }
            }

            Intent.ACTION_SEND_MULTIPLE -> {
                @Suppress("DEPRECATION")
                val shared = intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                val first = shared?.firstOrNull()
                if (first != null) {
                    queueUri(first, intent.type)
                } else {
                    toast("공유된 파일이 없습니다")
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun streamUriOf(intent: Intent): Uri? =
        intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)

    /** content:// · file:// 을 읽어 에디터로 보낸다. 텍스트가 아니면 안내하고 false. */
    private fun queueUri(uri: Uri, mimeType: String?): Boolean {
        if (isBinaryMime(mimeType)) {
            toast("텍스트 파일만 열 수 있습니다")
            return false
        }
        val content = readText(uri) ?: return false
        val name = resolveDisplayName(uri) ?: guessName(uri, mimeType)
        queue(PendingFile(name, content))
        return true
    }

    private fun queue(file: PendingFile) {
        pendingFile = file
        if (pageLoaded) {
            deliverPendingFile()
        }
    }

    private fun deliverPendingFile() {
        val file = pendingFile ?: return
        if (!pageLoaded) return
        pendingFile = null

        val script = "window.__openExternalFile && window.__openExternalFile(" +
            JSONObject.quote(file.name) + ", " + JSONObject.quote(file.content) + ");"
        webView.evaluateJavascript(script) { result ->
            if (result == null || result == "null" || result == "false") {
                Log.w(TAG, "openExternalFile failed: $result")
                toast("에디터에 파일을 열지 못했습니다")
                pendingFile = file
            }
        }
    }

    private fun readText(uri: Uri): String? {
        return try {
            val input: InputStream = contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("파일을 열 수 없습니다")
            input.use { stream ->
                val buffer = ByteArrayOutputStream()
                val chunk = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val read = stream.read(chunk)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_TEXT_BYTES) {
                        throw IllegalStateException("파일이 너무 큽니다 (8MB 까지)")
                    }
                    buffer.write(chunk, 0, read)
                }
                String(buffer.toByteArray(), Charsets.UTF_8).removePrefix("\uFEFF")
            }
        } catch (t: Throwable) {
            Log.w(TAG, "read failed: $uri", t)
            toast(t.message ?: "파일을 읽지 못했습니다")
            null
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        if (uri.scheme == "file") {
            return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        }
        return try {
            contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0 && cursor.moveToFirst()) {
                    cursor.getString(index)?.takeIf { it.isNotBlank() }
                } else {
                    null
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "display name failed: $uri", t)
            null
        }
    }

    private fun guessName(uri: Uri, mimeType: String?): String {
        val last = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        if (last != null && last.contains('.')) {
            return sanitize(last)
        }
        val base = last ?: "shared"
        return sanitize(base + extensionFor(mimeType))
    }

    private fun nameFromSubject(subject: String?): String {
        val base = subject?.trim()?.takeIf { it.isNotEmpty() } ?: "shared"
        val cleaned = sanitize(base)
        return if (cleaned.contains('.')) cleaned else "$cleaned.txt"
    }

    private fun safeFileName(name: String?): String {
        val raw = name?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_SHARED_NAME
        val cleaned = sanitize(raw)
        return if (cleaned.contains('.')) cleaned else "$cleaned.txt"
    }

    private fun sanitize(name: String): String {
        val cleaned = name
            .replace(Regex("[\\\\/:*?\"<>|\\r\\n\\t]"), "_")
            .trim()
        return if (cleaned.isEmpty()) DEFAULT_SHARED_NAME else cleaned.take(96)
    }

    private fun extensionFor(mimeType: String?): String = when (mimeType?.lowercase()) {
        "application/json" -> ".json"
        "application/javascript", "text/javascript" -> ".js"
        "application/xml", "text/xml" -> ".xml"
        "text/html" -> ".html"
        "text/css" -> ".css"
        "text/markdown", "text/x-markdown" -> ".md"
        "text/csv" -> ".csv"
        else -> ".txt"
    }

    private fun mimeTypeOf(name: String): String {
        return when (name.substringAfterLast('.', "").lowercase()) {
            "json" -> "application/json"
            "js" -> "application/javascript"
            "xml" -> "application/xml"
            "html", "htm" -> "text/html"
            "css" -> "text/css"
            "md", "markdown" -> "text/markdown"
            "csv" -> "text/csv"
            "tsv" -> "text/tab-separated-values"
            "yml", "yaml" -> "text/yaml"
            else -> "text/plain"
        }
    }

    private fun isBinaryMime(mimeType: String?): Boolean {
        val mime = mimeType?.lowercase() ?: return false
        return mime.startsWith("image/") ||
            mime.startsWith("audio/") ||
            mime.startsWith("video/") ||
            mime == "application/pdf" ||
            mime == "application/zip"
    }

    /* ================= 기타 ================= */

    private fun openInOtherApp(target: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, target))
        } catch (e: ActivityNotFoundException) {
            toast("연결된 앱이 없습니다")
        }
        // true 를 돌려주었으므로 WebView 는 그 주소를 열지 않고 에디터 화면을 그대로 둔다.
    }

    @Suppress("DEPRECATION")
    private fun applySystemBarColors() {
        val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        window.statusBarColor = Color.parseColor(if (dark) "#15181D" else "#F4F5F7")
        window.navigationBarColor = Color.parseColor(if (dark) "#15181D" else "#F4F5F7")

        var flags = window.decorView.systemUiVisibility
        flags = if (dark) {
            (flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()) and
                View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
        } else {
            flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
        window.decorView.systemUiVisibility = flags
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
