package com.jevano.pqcvault

import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var keyInfoText: TextView
    private var loadedKeyContent: String? = null
    private var loadedPublicKey: String? = null
    private var pendingGeneratedKey: String? = null
    private var pendingInputUri: Uri? = null
    private var pendingMode: String = ""

    // 1. Pilih lokasi simpan anak kunci baru
    private val saveKeyLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val keyData = pendingGeneratedKey ?: return@registerForActivityResult
        if (uri != null) {
            contentResolver.openOutputStream(uri)?.use { it.write(keyData.toByteArray()) }
            loadedKeyContent = keyData
            loadedPublicKey = VaultNative.extractPublicKey(keyData)
            keyInfoText.text = "Anak kunci aktif: ${getFileName(uri)}\nPubKey: ${loadedPublicKey?.take(36)}..."
            statusText.text = "[+] Kunci ML-KEM-768 + X25519 tersimpan!"
        }
    }

    // 2. Pilih lokasi anak kunci yang sudah ada
    private val loadKeyLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
            val pub = VaultNative.extractPublicKey(text)
            if (pub.startsWith("ERROR")) {
                statusText.text = "[!] $pub"
            } else {
                loadedKeyContent = text
                loadedPublicKey = pub
                keyInfoText.text = "Anak kunci aktif: ${getFileName(uri)}\nPubKey: ${pub.take(36)}..."
                statusText.text = "[+] Anak kunci berhasil dimuat."
            }
        }
    }

    // 3. Pilih file input (Encrypt / Decrypt)
    private val pickInputLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            pendingInputUri = uri
            val origName = getFileName(uri)
            val suggestedName = if (pendingMode == "ENC") "$origName.age" else origName.removeSuffix(".age")
            saveOutputLauncher.launch(suggestedName)
        }
    }

    // 4. Pilih lokasi simpan hasil Encrypt / Decrypt (Streaming 5GB+)
    private val saveOutputLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { outUri ->
        val inUri = pendingInputUri ?: return@registerForActivityResult
        if (outUri == null) return@registerForActivityResult

        statusText.text = "[*] Memproses streaming (aman untuk file 5GB+)..."
        thread {
            val result = try {
                val inPfd = contentResolver.openFileDescriptor(inUri, "r")!!
                val outPfd = contentResolver.openFileDescriptor(outUri, "w")!!
                val res = if (pendingMode == "ENC") {
                    VaultNative.encryptFd(inPfd.detachFd(), outPfd.detachFd(), loadedPublicKey!!)
                } else {
                    VaultNative.decryptFd(inPfd.detachFd(), outPfd.detachFd(), loadedKeyContent!!)
                }
                inPfd.close()
                outPfd.close()
                res
            } catch (e: Exception) {
                "ERROR: ${e.message}"
            }

            runOnUiThread {
                statusText.text = if (result == "OK") "[+] Selesai! File tersimpan ke ${getFileName(outUri)}" else "[!] $result"
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
            setBackgroundColor(Color.parseColor("#121212"))
        }

        val title = TextView(this).apply {
            text = "PQC LOCAL DROP VAULT"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#00E676"))
        }

        keyInfoText = TextView(this).apply {
            text = "Anak kunci aktif: Belum dipilih"
            textSize = 13f
            setTextColor(Color.LTGRAY)
            setPadding(0, 24, 0, 32)
        }

        fun makeBtn(label: String, bgHex: String, onClick: () -> Unit): Button {
            return Button(this).apply {
                text = label
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor(bgHex))
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                lp.setMargins(0, 16, 0, 16)
                layoutParams = lp
                setOnClickListener { onClick() }
            }
        }

        val btnGen = makeBtn("1. Generate Anak Kunci Baru (Pilih Folder)", "#1E88E5") {
            statusText.text = "[*] Membuat kunci ML-KEM-768 + X25519..."
            pendingGeneratedKey = VaultNative.generateKeypair()
            saveKeyLauncher.launch("master_pq.key")
        }

        val btnLoad = makeBtn("2. Pilih File Anak Kunci (*.key)", "#3949AB") {
            loadKeyLauncher.launch(arrayOf("*/*"))
        }

        val btnEnc = makeBtn("3. Encrypt File (Streaming 5GB+)", "#00897B") {
            if (loadedPublicKey == null) {
                statusText.text = "[!] Pilih atau generate anak kunci dulu!"
            } else {
                pendingMode = "ENC"
                pickInputLauncher.launch(arrayOf("*/*"))
            }
        }

        val btnDec = makeBtn("4. Decrypt File (.age)", "#F4511E") {
            if (loadedKeyContent == null) {
                statusText.text = "[!] Pilih file anak kunci (*.key) dulu!"
            } else {
                pendingMode = "DEC"
                pickInputLauncher.launch(arrayOf("*/*"))
            }
        }

        statusText = TextView(this).apply {
            text = "Siap. Algoritma: ML-KEM-768 + X25519 (.age)"
            textSize = 14f
            setTextColor(Color.parseColor("#80CBC4"))
            setPadding(0, 36, 0, 0)
        }

        layout.addView(title)
        layout.addView(keyInfoText)
        layout.addView(btnGen)
        layout.addView(btnLoad)
        layout.addView(btnEnc)
        layout.addView(btnDec)
        layout.addView(statusText)

        setContentView(ScrollView(this).apply { addView(layout) })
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
