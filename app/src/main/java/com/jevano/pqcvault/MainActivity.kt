package com.jevano.pqcvault

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var keyBadgeText: TextView
    private lateinit var keyNameText: TextView
    private lateinit var keyPubText: TextView
    private lateinit var outDirText: TextView
    private lateinit var btnModeToggle: Button
    private lateinit var btnDeleteSrcToggle: Button
    private lateinit var btnGen: Button
    private lateinit var btnLoad: Button
    private lateinit var btnEnc: Button
    private lateinit var btnDec: Button

    private var loadedKeyContent: String? = null
    private var loadedPublicKey: String? = null
    private var pendingGeneratedKey: String? = null
    private var pendingInputUri: Uri? = null
    private var pendingMode: String = ""

    private val prefs by lazy { getSharedPreferences("pqc_vault_prefs", Context.MODE_PRIVATE) }

    private fun isAutoSave(): Boolean = prefs.getBoolean("auto_save_dir", true)
    private fun isAutoDeleteSrc(): Boolean = prefs.getBoolean("auto_delete_src", false)
    private fun getSavedOutputTreeUri(): Uri? {
        val raw = prefs.getString("output_tree_uri", null) ?: return null
        return try { Uri.parse(raw) } catch (_: Exception) { null }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun makeCardBg(fillHex: String, strokeHex: String, radiusDp: Int = 16): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(Color.parseColor(fillHex))
            setStroke(dp(1), Color.parseColor(strokeHex))
        }
    }

    private fun setBusy(busy: Boolean) {
        val controls = listOf(btnGen, btnLoad, btnEnc, btnDec, btnModeToggle, btnDeleteSrcToggle)
        controls.forEach {
            it.isEnabled = !busy
            it.alpha = if (busy) 0.5f else 1.0f
        }
    }

    private fun refreshOutputSettingsUI() {
        val treeUri = getSavedOutputTreeUri()
        val folderLabel = if (treeUri != null) {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            docId.substringAfter(":").ifBlank { docId }
        } else {
            "Belum diatur (otomatis pakai Save As)"
        }
        outDirText.text = "Folder Output: $folderLabel"

        if (isAutoSave()) {
            btnModeToggle.text = "⚡ Mode Output: Auto-Save ke Folder"
            btnModeToggle.setTextColor(Color.parseColor("#34D399"))
            btnModeToggle.background = makeCardBg("#064E3B", "#059669", 12)
        } else {
            btnModeToggle.text = "📂 Mode Output: Tanya Lokasi Tiap Kali"
            btnModeToggle.setTextColor(Color.parseColor("#93C5FD"))
            btnModeToggle.background = makeCardBg("#172554", "#1D4ED8", 12)
        }

        if (isAutoDeleteSrc()) {
            btnDeleteSrcToggle.text = "🗑 File Sumber: Hapus Otomatis Setelah Sukses"
            btnDeleteSrcToggle.setTextColor(Color.parseColor("#FCA5A5"))
            btnDeleteSrcToggle.background = makeCardBg("#450A0A", "#DC2626", 12)
        } else {
            btnDeleteSrcToggle.text = "🛡 File Sumber: Biarkan Tetap Ada (Aman)"
            btnDeleteSrcToggle.setTextColor(Color.parseColor("#CBD5E1"))
            btnDeleteSrcToggle.background = makeCardBg("#111827", "#1E293B", 12)
        }
    }

    private fun updateKeyCard(fileName: String, pubKey: String) {
        keyBadgeText.text = "● KEY LOADED • ML-KEM-768 + X25519"
        keyBadgeText.setTextColor(Color.parseColor("#10B981"))
        keyBadgeText.background = makeCardBg("#064E3B", "#059669", 50)
        keyNameText.text = fileName
        keyPubText.text = pubKey
        keyPubText.visibility = View.VISIBLE
    }

    private val pickOutputDirLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            try {
                contentResolver.takePersistableUriPermission(uri, flags)
            } catch (_: Exception) { }
            prefs.edit().putString("output_tree_uri", uri.toString()).putBoolean("auto_save_dir", true).apply()
            refreshOutputSettingsUI()
            statusText.text = "[OK] Folder output tersimpan & Auto-Save diaktifkan."
            statusText.setTextColor(Color.parseColor("#34D399"))
        }
    }

    private val saveKeyLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val keyData = pendingGeneratedKey ?: return@registerForActivityResult
        if (uri != null) {
            try {
                contentResolver.openOutputStream(uri)?.use { it.write(keyData.toByteArray()) }
                val pub = VaultNative.extractPublicKey(keyData)
                loadedKeyContent = keyData
                loadedPublicKey = pub
                updateKeyCard(getFileName(uri), pub)
                statusText.text = "[OK] Anak kunci kuantum berhasil dibuat & disimpan."
                statusText.setTextColor(Color.parseColor("#34D399"))
            } catch (e: Exception) {
                statusText.text = "[ERR] Gagal menyimpan kunci: ${e.message}"
                statusText.setTextColor(Color.parseColor("#F87171"))
            }
        }
    }

    private val loadKeyLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                val text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
                val pub = VaultNative.extractPublicKey(text)
                if (pub.startsWith("ERROR")) {
                    statusText.text = "[ERR] $pub"
                    statusText.setTextColor(Color.parseColor("#F87171"))
                } else {
                    loadedKeyContent = text
                    loadedPublicKey = pub
                    updateKeyCard(getFileName(uri), pub)
                    statusText.text = "[OK] Anak kunci siap digunakan."
                    statusText.setTextColor(Color.parseColor("#34D399"))
                }
            } catch (e: Exception) {
                statusText.text = "[ERR] Gagal membaca file kunci: ${e.message}"
                statusText.setTextColor(Color.parseColor("#F87171"))
            }
        }
    }

    private val pickInputLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            pendingInputUri = uri
            val origName = getFileName(uri)
            val suggestedName = if (pendingMode == "ENC") "$origName.age" else origName.removeSuffix(".age")

            val treeUri = getSavedOutputTreeUri()
            if (isAutoSave() && treeUri != null) {
                try {
                    val parentDocId = DocumentsContract.getTreeDocumentId(treeUri)
                    val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
                    val mime = if (pendingMode == "ENC") "application/octet-stream" else "*/*"
                    val outUri = DocumentsContract.createDocument(contentResolver, parentUri, mime, suggestedName)
                    if (outUri != null) {
                        runStreamingJob(uri, outUri, suggestedName)
                        return@registerForActivityResult
                    }
                } catch (_: Exception) { }
            }
            saveOutputLauncher.launch(suggestedName)
        }
    }

    private val saveOutputLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { outUri ->
        val inUri = pendingInputUri ?: return@registerForActivityResult
        if (outUri == null) return@registerForActivityResult
        runStreamingJob(inUri, outUri, getFileName(outUri))
    }

    private fun runStreamingJob(inUri: Uri, outUri: Uri, outDisplayName: String) {
        setBusy(true)
        statusText.text = "[RUN] Streaming chunked I/O sedang berjalan (aman untuk 5GB+)..."
        statusText.setTextColor(Color.parseColor("#38BDF8"))

        val deleteAfter = isAutoDeleteSrc()
        val modeSnapshot = pendingMode

        thread {
            val startTime = System.currentTimeMillis()
            val result = try {
                val inPfd = contentResolver.openFileDescriptor(inUri, "r")!!
                val outPfd = contentResolver.openFileDescriptor(outUri, "w")!!
                val res = if (modeSnapshot == "ENC") {
                    VaultNative.encryptFd(inPfd.detachFd(), outPfd.detachFd(), loadedPublicKey!!)
                } else {
                    VaultNative.decryptFd(inPfd.detachFd(), outPfd.detachFd(), loadedKeyContent!!)
                }
                inPfd.close()
                outPfd.close()
                if (res == "OK" && deleteAfter) {
                    try { DocumentsContract.deleteDocument(contentResolver, inUri) } catch (_: Exception) { }
                }
                res
            } catch (e: Exception) {
                "ERROR: ${e.message}"
            }
            val elapsedSec = String.format("%.2f", (System.currentTimeMillis() - startTime) / 1000.0)

            runOnUiThread {
                setBusy(false)
                if (result == "OK") {
                    statusText.text = "[DONE] ${elapsedSec}d -> $outDisplayName"
                    statusText.setTextColor(Color.parseColor("#34D399"))
                } else {
                    statusText.text = "[FAIL] $result"
                    statusText.setTextColor(Color.parseColor("#F87171"))
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportActionBar?.hide()

        window.statusBarColor = Color.parseColor("#090D16")
        window.navigationBarColor = Color.parseColor("#090D16")

        val rootScroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(Color.parseColor("#090D16"))
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(28))
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT_WATCH) {
            rootScroll.setOnApplyWindowInsetsListener { _, insets ->
                @Suppress("DEPRECATION")
                val topInset = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                val bottomInset = insets.systemWindowInsetBottom
                container.setPadding(dp(20), topInset + dp(20), dp(20), bottomInset + dp(24))
                insets
            }
        }

        val brandTag = TextView(this).apply {
            text = "POST-QUANTUM ZERO-TRUST VAULT"
            textSize = 11f
            letterSpacing = 0.14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#10B981"))
        }

        val title = TextView(this).apply {
            text = "PQC Local Drop Vault"
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#F8FAFC"))
            setPadding(0, dp(4), 0, dp(4))
        }

        val subtitle = TextView(this).apply {
            text = "Hybrid ML-KEM-768 + X25519 • Native Rust Streaming Engine"
            textSize = 13f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 0, 0, dp(18))
        }

        // Key Status Card
        val keyCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeCardBg("#111827", "#1E293B", 18)
            setPadding(dp(18), dp(14), dp(18), dp(14))
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.setMargins(0, 0, 0, dp(16))
            layoutParams = lp
        }

        keyBadgeText = TextView(this).apply {
            text = "○ NO ACTIVE KEY"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#FBBF24"))
            background = makeCardBg("#451A03", "#92400E", 50)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        keyNameText = TextView(this).apply {
            text = "Pilih atau buat anak kunci (*.key) terlebih dahulu"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(0, dp(8), 0, dp(2))
        }

        keyPubText = TextView(this).apply {
            text = ""
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#64748B"))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.MIDDLE
            visibility = View.GONE
            setPadding(0, dp(4), 0, 0)
        }

        keyCard.addView(keyBadgeText)
        keyCard.addView(keyNameText)
        keyCard.addView(keyPubText)

        fun makeActionButton(
            label: String,
            fillHex: String,
            strokeHex: String,
            textHex: String,
            marginBottomDp: Int = 10,
            onClick: () -> Unit
        ): Button {
            return Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 13.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor(textHex))
                background = makeCardBg(fillHex, strokeHex, 14)
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(14), dp(16), dp(14))
                stateListAnimator = null
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                lp.setMargins(0, 0, 0, dp(marginBottomDp))
                layoutParams = lp
                setOnClickListener { onClick() }
            }
        }

        btnGen = makeActionButton("＋   Generate Anak Kunci Baru (Pilih Folder)", "#1E293B", "#334155", "#F8FAFC") {
            statusText.text = "[*] Membangkitkan entropi ML-KEM-768 + X25519..."
            statusText.setTextColor(Color.parseColor("#38BDF8"))
            pendingGeneratedKey = VaultNative.generateKeypair()
            saveKeyLauncher.launch("master_pq.key")
        }

        btnLoad = makeActionButton("🔑   Muat Anak Kunci dari Penyimpanan (*.key)", "#111827", "#1E293B", "#CBD5E1", 16) {
            loadKeyLauncher.launch(arrayOf("*/*"))
        }

        btnEnc = makeActionButton("🔒   Enkripsi File ke Format .age (5GB+ Ready)", "#059669", "#10B981", "#FFFFFF") {
            if (loadedPublicKey == null) {
                statusText.text = "[!] Muat atau buat anak kunci dulu sebelum enkripsi."
                statusText.setTextColor(Color.parseColor("#FBBF24"))
            } else {
                pendingMode = "ENC"
                pickInputLauncher.launch(arrayOf("*/*"))
            }
        }

        btnDec = makeActionButton("🔓   Dekripsi File Terkunci (.age)", "#172554", "#1D4ED8", "#93C5FD", 16) {
            if (loadedKeyContent == null) {
                statusText.text = "[!] Muat file anak kunci (*.key) dulu sebelum dekripsi."
                statusText.setTextColor(Color.parseColor("#FBBF24"))
            } else {
                pendingMode = "DEC"
                pickInputLauncher.launch(arrayOf("*/*"))
            }
        }

        // Output Preferences Card
        val outCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeCardBg("#111827", "#1E293B", 16)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.setMargins(0, 0, 0, dp(14))
            layoutParams = lp
        }

        val outTitle = TextView(this).apply {
            text = "PENGATURAN OUTPUT ENCRYPT / DECRYPT"
            textSize = 10.5f
            letterSpacing = 0.1f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#94A3B8"))
        }

        outDirText = TextView(this).apply {
            text = ""
            textSize = 12.5f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(0, dp(6), 0, dp(10))
        }

        val btnPickDir = Button(this).apply {
            text = "📁   Atur Folder Output Default"
            isAllCaps = false
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#F8FAFC"))
            background = makeCardBg("#1E293B", "#475569", 12)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(11), dp(14), dp(11))
            stateListAnimator = null
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.setMargins(0, 0, 0, dp(8))
            layoutParams = lp
            setOnClickListener { pickOutputDirLauncher.launch(getSavedOutputTreeUri()) }
        }

        btnModeToggle = Button(this).apply {
            isAllCaps = false
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(11), dp(14), dp(11))
            stateListAnimator = null
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.setMargins(0, 0, 0, dp(8))
            layoutParams = lp
            setOnClickListener {
                prefs.edit().putBoolean("auto_save_dir", !isAutoSave()).apply()
                refreshOutputSettingsUI()
            }
        }

        btnDeleteSrcToggle = Button(this).apply {
            isAllCaps = false
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(11), dp(14), dp(11))
            stateListAnimator = null
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setOnClickListener {
                prefs.edit().putBoolean("auto_delete_src", !isAutoDeleteSrc()).apply()
                refreshOutputSettingsUI()
            }
        }

        outCard.addView(outTitle)
        outCard.addView(outDirText)
        outCard.addView(btnPickDir)
        outCard.addView(btnModeToggle)
        outCard.addView(btnDeleteSrcToggle)

        // Console Status Box
        val logCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeCardBg("#0B0F19", "#1E293B", 14)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }

        statusText = TextView(this).apply {
            text = "[READY] Rust core aktif • Zero-RAM-bloat streaming siap."
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#94A3B8"))
        }

        logCard.addView(statusText)

        container.addView(brandTag)
        container.addView(title)
        container.addView(subtitle)
        container.addView(keyCard)
        container.addView(btnGen)
        container.addView(btnLoad)
        container.addView(btnEnc)
        container.addView(btnDec)
        container.addView(outCard)
        container.addView(logCard)

        refreshOutputSettingsUI()
        rootScroll.addView(container)
        setContentView(rootScroll)
    }

    private fun getFileName(uri: Uri): String {
        var name = "file"
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) name = cursor.getString(idx)
            }
        }
        return name
    }
}
