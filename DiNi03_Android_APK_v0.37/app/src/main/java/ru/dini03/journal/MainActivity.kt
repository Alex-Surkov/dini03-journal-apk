package ru.dini03.journal

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.documentfile.provider.DocumentFile
import org.json.JSONObject
import java.io.OutputStream

class MainActivity : AppCompatActivity() {

    companion object {
        private const val PREFS_NAME = "dini03_apk_prefs"
        private const val KEY_TREE_URI = "saf_tree_uri"
        private const val STABLE_BASE_URL = "https://dini03.local/"
        private const val BUILTIN_VERSION_MAJOR = 0
        private const val BUILTIN_VERSION_MINOR = 37
    }

    private lateinit var webView: WebView
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var loadedHtmlSource: String = "builtin"

    private val folderPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uri = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && uri != null) {
            val takeFlags = (result.data?.flags ?: 0) and
                (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            val safeFlags = if (takeFlags != 0) takeFlags else (
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            try {
                contentResolver.takePersistableUriPermission(uri, safeFlags)
            } catch (_: Exception) {
            }
            saveTreeUri(uri)
            val folderLabel = getSavedFolderLabel()
            Toast.makeText(this, "Папка привязана: $folderLabel", Toast.LENGTH_SHORT).show()
            notifyJsFolderSelected(folderLabel, true)
        } else {
            notifyJsFolderSelected(getSavedFolderLabel(), false)
        }
    }

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val cb = filePathCallback
        filePathCallback = null
        if (cb == null) return@registerForActivityResult

        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val data = result.data!!
            val uris = mutableListOf<Uri>()
            val clipData = data.clipData
            if (clipData != null && clipData.itemCount > 0) {
                for (i in 0 until clipData.itemCount) {
                    clipData.getItemAt(i).uri?.let { uris.add(it) }
                }
            } else {
                data.data?.let { uris.add(it) }
            }
            cb.onReceiveValue(if (uris.isNotEmpty()) uris.toTypedArray() else null)
        } else {
            cb.onReceiveValue(null)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        webView = WebView(this)
        webView.setBackgroundColor(Color.parseColor("#0B1120"))
        setContentView(webView)

        val settings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.allowFileAccess = true
        settings.allowContentAccess = true
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.builtInZoomControls = false
        settings.displayZoomControls = false
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.textZoom = 100

        webView.addJavascriptInterface(DiNiNativeBridge(), "DiNiNative")

        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                webView.evaluateJavascript(
                    "if (typeof updateSaveTargetUi === 'function') updateSaveTargetUi();",
                    null
                )
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                this@MainActivity.filePathCallback?.onReceiveValue(null)
                this@MainActivity.filePathCallback = filePathCallback

                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    if (fileChooserParams?.mode == FileChooserParams.MODE_OPEN_MULTIPLE) {
                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    }
                }
                return try {
                    fileChooserLauncher.launch(intent)
                    true
                } catch (e: Exception) {
                    this@MainActivity.filePathCallback = null
                    Toast.makeText(
                        this@MainActivity,
                        "Не удалось открыть выбор файла: ${e.message}",
                        Toast.LENGTH_SHORT
                    ).show()
                    false
                }
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                webView.evaluateJavascript(
                    "if (typeof window.handleAndroidBack === 'function') { window.handleAndroidBack(); }",
                    null
                )
            }
        })

        loadJournalHtml()
    }

    private fun saveTreeUri(uri: Uri) {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .edit()
            .putString(KEY_TREE_URI, uri.toString())
            .apply()
    }

    private fun getSavedTreeUri(): Uri? {
        val raw = getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getString(KEY_TREE_URI, null)
        return if (!raw.isNullOrBlank()) Uri.parse(raw) else null
    }

    private fun getSavedTreeDocumentFile(): DocumentFile? {
        val uri = getSavedTreeUri() ?: return null
        val tree = DocumentFile.fromTreeUri(this, uri) ?: return null
        return if (tree.exists() && tree.canWrite()) tree else null
    }

    private fun getSavedFolderLabel(): String {
        val uri = getSavedTreeUri() ?: return ""
        val tree = DocumentFile.fromTreeUri(this, uri)
        if (tree == null || !tree.exists() || !tree.canWrite()) return ""
        return try {
            val docId = DocumentsContract.getTreeDocumentId(uri)
            val colonIdx = docId.indexOf(':')
            if (colonIdx != -1 && colonIdx < docId.length - 1) {
                docId.substring(colonIdx + 1)
            } else {
                tree.name ?: "Папка"
            }
        } catch (_: Exception) {
            tree.name ?: "Папка"
        }
    }

    private fun notifyJsFolderSelected(folderLabel: String, ok: Boolean) {
        val quoted = JSONObject.quote(folderLabel)
        runOnUiThread {
            webView.evaluateJavascript(
                "if (typeof window.onDiNiNativeFolderSelected === 'function') { window.onDiNiNativeFolderSelected($quoted, $ok); }",
                null
            )
        }
    }

    private fun parseJournalVersion(name: String): Pair<Int, Int>? {
        val m = Regex("dini03_journal_v(\\d+)\\.(\\d+)\\.html$", RegexOption.IGNORE_CASE).find(name)
            ?: return null
        val maj = m.groupValues[1].toIntOrNull() ?: return null
        val min = m.groupValues[2].toIntOrNull() ?: return null
        return Pair(maj, min)
    }

    private fun tryReadExternalJournalHtml(): Pair<String, String>? {
        val tree = getSavedTreeDocumentFile() ?: return null
        val files = try {
            tree.listFiles()
        } catch (_: Exception) {
            return null
        }

        // Priority 1: explicit override file `dini03_journal.html`
        var chosen: DocumentFile? = files.firstOrNull {
            it.isFile && it.name.equals("dini03_journal.html", ignoreCase = true)
        }

        // Priority 2: highest `dini03_journal_vX.Y.html` with version >= built-in version
        if (chosen == null) {
            var bestVer = Pair(BUILTIN_VERSION_MAJOR, BUILTIN_VERSION_MINOR)
            for (f in files) {
                val nm = f.name ?: continue
                if (!f.isFile) continue
                val ver = parseJournalVersion(nm) ?: continue
                val isNewerOrEqual = (ver.first > bestVer.first) ||
                    (ver.first == bestVer.first && ver.second >= bestVer.second)
                if (isNewerOrEqual) {
                    bestVer = ver
                    chosen = f
                }
            }
        }

        val target = chosen ?: return null
        return try {
            contentResolver.openInputStream(target.uri)?.use { ins ->
                val text = ins.bufferedReader(Charsets.UTF_8).readText()
                if (text.contains("<!DOCTYPE html>", ignoreCase = true) && text.length > 10000) {
                    Pair(target.name ?: "dini03_journal.html", text)
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun readBuiltinJournalHtml(): String {
        return assets.open("dini03_journal.html").bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    private fun loadJournalHtml() {
        val ext = tryReadExternalJournalHtml()
        val htmlContent: String
        if (ext != null) {
            loadedHtmlSource = "external:${ext.first}"
            htmlContent = ext.second
        } else {
            loadedHtmlSource = "builtin"
            htmlContent = readBuiltinJournalHtml()
        }
        webView.loadDataWithBaseURL(
            STABLE_BASE_URL,
            htmlContent,
            "text/html",
            "UTF-8",
            null
        )
    }

    private fun findExactFile(tree: DocumentFile, filename: String): DocumentFile? {
        val direct = tree.findFile(filename)
        if (direct != null && direct.isFile) return direct
        return try {
            tree.listFiles().firstOrNull { it.isFile && it.name.equals(filename, ignoreCase = true) }
        } catch (_: Exception) {
            null
        }
    }

    private fun openTruncatedOutputStream(uri: Uri): OutputStream? {
        for (mode in listOf("wt", "rwt", "w")) {
            try {
                val os = contentResolver.openOutputStream(uri, mode)
                if (os != null) return os
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun writeBytesToSafFolder(filename: String, data: ByteArray, mimeType: String): String {
        val tree = getSavedTreeDocumentFile()
            ?: return "ERR:Папка сохранения не выбрана"

        return try {
            var target = findExactFile(tree, filename)
            if (target == null) {
                val createMime = if (filename.contains('.')) "application/octet-stream" else mimeType
                target = tree.createFile(createMime, filename)
                    ?: tree.createFile(mimeType, filename)
                    ?: return "ERR:Не удалось создать файл $filename"
            }
            val os = openTruncatedOutputStream(target.uri)
                ?: return "ERR:Нет доступа на запись в $filename"
            os.use {
                it.write(data)
                it.flush()
            }
            "OK:${target.name ?: filename}"
        } catch (e: Exception) {
            "ERR:${e.message ?: "Ошибка записи"}"
        }
    }

    inner class DiNiNativeBridge {

        @JavascriptInterface
        fun getFolderName(): String {
            return getSavedFolderLabel()
        }

        @JavascriptInterface
        fun getLoadedHtmlSource(): String {
            return loadedHtmlSource
        }

        @JavascriptInterface
        fun chooseFolder() {
            runOnUiThread {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                    addFlags(
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                            Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
                    )
                }
                try {
                    folderPickerLauncher.launch(intent)
                } catch (e: Exception) {
                    Toast.makeText(
                        this@MainActivity,
                        "Не удалось открыть выбор папки: ${e.message}",
                        Toast.LENGTH_LONG
                    ).show()
                    notifyJsFolderSelected(getSavedFolderLabel(), false)
                }
            }
        }

        @JavascriptInterface
        fun saveTextFile(filename: String, text: String, mimeType: String): String {
            return writeBytesToSafFolder(
                filename,
                text.toByteArray(Charsets.UTF_8),
                mimeType.ifBlank { "application/json" }
            )
        }

        @JavascriptInterface
        fun saveBase64File(filename: String, base64Data: String, mimeType: String): String {
            return try {
                val bytes = Base64.decode(base64Data, Base64.DEFAULT)
                val res = writeBytesToSafFolder(
                    filename,
                    bytes,
                    mimeType.ifBlank { "application/octet-stream" }
                )
                runOnUiThread {
                    if (res.startsWith("OK:")) {
                        Toast.makeText(
                            this@MainActivity,
                            "Сохранено: ${res.removePrefix("OK:")}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                res
            } catch (e: Exception) {
                "ERR:${e.message ?: "Ошибка декодирования файла"}"
            }
        }

        @JavascriptInterface
        fun reloadJournalHtml() {
            runOnUiThread {
                loadJournalHtml()
                val msg = if (loadedHtmlSource.startsWith("external:")) {
                    "Загружен: ${loadedHtmlSource.removePrefix("external:")}"
                } else {
                    "Загружен встроенный журнал v0.37"
                }
                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
            }
        }

        @JavascriptInterface
        fun exitApp() {
            runOnUiThread {
                finish()
            }
        }
    }
}
