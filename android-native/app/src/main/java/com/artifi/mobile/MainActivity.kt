package com.artifi.mobile

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private lateinit var serverInput: EditText
    private val preferences by lazy { getSharedPreferences("artifi", MODE_PRIVATE) }
    private val fileWorker = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        render()
        handleIncomingIntent(intent)
    }

    private fun render() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(28), dp(24), dp(20))
            setBackgroundColor(0xFFEDF3EF.toInt())
        }
        root.addView(TextView(this).apply {
            text = "A"
            textSize = 58f
            gravity = Gravity.CENTER
            setTextColor(0xFF167568.toInt())
        }, matchWidth())
        root.addView(TextView(this).apply {
            text = "ARTIFI"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(0xFF172722.toInt())
        }, matchWidth())
        root.addView(TextView(this).apply {
            text = "Allow microphone and display-over-apps access. After setup, tap the resume notification after a reboot. Android requires that tap before background microphone listening can restart."
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(20))
            setTextColor(0xFF52665E.toInt())
        }, matchWidth())

        serverInput = EditText(this).apply {
            hint = "Artifi server URL"
            singleLine = true
            setText(preferences.getString("server", "http://127.0.0.1:8080"))
        }
        root.addView(serverInput, matchWidth())
        root.addView(makeButton("Start background voice") { prepareStart() }, matchWidth())
        root.addView(makeButton("Ask Artifi") { askArtifi() }, matchWidth())
        root.addView(makeButton("Share a file") { chooseFile() }, matchWidth())
        root.addView(makeButton("Take a photo") { takePhoto() }, matchWidth())
        root.addView(makeButton("History") { showHistory() }, matchWidth())
        root.addView(makeButton("Workspaces · ${ArtifiStore.activeWorkspace(this)}") { showWorkspaces() }, matchWidth())
        root.addView(makeButton("Stop background voice") {
            stopService(Intent(this, FloatingWakeService::class.java))
            preferences.edit().putBoolean("start_after_reboot", false).apply()
            Toast.makeText(this, "Artifi microphone stopped", Toast.LENGTH_SHORT).show()
        }, matchWidth())
        setContentView(root)
        if (intent?.action == ACTION_RESUME_VOICE) {
            root.postDelayed({ prepareStart() }, 350)
        }
    }

    private fun showHistory() {
        val content = newPage("History")
        val entries = ArtifiStore.history(this)
        if (entries.isEmpty()) {
            content.addView(pageText("No conversations yet. Your voice questions and Artifi replies will appear here."), matchWidth())
        } else {
            entries.forEach { entry ->
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                    setBackgroundColor(0xFFFFFFFF.toInt())
                }
                card.addView(pageText("${entry.workspace} · ${ArtifiStore.formatTimestamp(entry.timestamp)}"), matchWidth())
                card.addView(pageText("You: ${entry.query}"), matchWidth())
                card.addView(pageText("Artifi: ${entry.answer}"), matchWidth())
                content.addView(card, matchWidth())
                content.addView(TextView(this).apply { height = dp(8) })
            }
        }
        setContentView(ScrollView(this).apply { addView(content) })
    }

    private fun showWorkspaces() {
        val content = newPage("Workspaces")
        content.addView(pageText("Choose a workspace for new voice requests, or create one for a new project."), matchWidth())
        val nameInput = EditText(this).apply {
            hint = "New workspace name"
            singleLine = true
        }
        content.addView(nameInput, matchWidth())
        content.addView(makeButton("Create workspace") {
            val created = ArtifiStore.createWorkspace(this, nameInput.text.toString())
            if (created == null) {
                Toast.makeText(this, "Use a unique name between 2 and 48 characters", Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this, "$created created", Toast.LENGTH_SHORT).show()
                showWorkspaces()
            }
        }, matchWidth())
        ArtifiStore.workspaces(this).forEach { workspace ->
            val selected = workspace == ArtifiStore.activeWorkspace(this)
            content.addView(makeButton(if (selected) "$workspace · selected" else workspace) {
                ArtifiStore.selectWorkspace(this, workspace)
                showWorkspaces()
            }, matchWidth())
        }
        setContentView(ScrollView(this).apply { addView(content) })
    }

    private fun newPage(title: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(24), dp(20), dp(24))
        setBackgroundColor(0xFFEDF3EF.toInt())
        addView(pageText("A"), matchWidth())
        addView(pageText(title), matchWidth())
        addView(makeButton("Back") { render() }, matchWidth())
    }

    private fun pageText(textValue: String) = TextView(this).apply {
        text = textValue
        textSize = 15f
        setTextColor(0xFF172722.toInt())
        setPadding(0, dp(7), 0, dp(7))
    }

    private fun prepareStart() {
        val url = serverInput.text.toString().trim().trimEnd('/')
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            Toast.makeText(this, "Enter a valid server URL", Toast.LENGTH_SHORT).show()
            return
        }
        preferences.edit().putString("server", url).apply()

        val missing = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (missing.isNotEmpty()) {
            requestPermissions(missing.toTypedArray(), REQUEST_PERMISSIONS)
            return
        }
        requestOverlayIfNeeded()
    }

    private fun requestOverlayIfNeeded() {
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            startActivityForResult(intent, REQUEST_OVERLAY)
            return
        }
        startVoiceService()
    }

    @Deprecated("Permission result is required for Android runtime permission flow")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode != REQUEST_PERMISSIONS) return
        if (results.isNotEmpty() && results.all { it == PackageManager.PERMISSION_GRANTED }) {
            requestOverlayIfNeeded()
        } else {
            Toast.makeText(this, "Microphone permission is required for voice activation", Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("Overlay permission returns through activity result")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_OVERLAY) {
            if (Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)) startVoiceService()
            else Toast.makeText(this, "Allow Display over other apps to show the A bubble", Toast.LENGTH_LONG).show()
        }
    }

    private fun startVoiceService() {
        preferences.edit().putBoolean("start_after_reboot", true).apply()
        val serviceIntent = Intent(this, FloatingWakeService::class.java)
            .putExtra(FloatingWakeService.EXTRA_SERVER, serverInput.text.toString().trim().trimEnd('/'))
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(serviceIntent) else startService(serviceIntent)
        Toast.makeText(this, "Artifi background voice started", Toast.LENGTH_SHORT).show()
    }

    private fun openChat() {
        askArtifi()
    }

    private fun askArtifi() {
        val input = EditText(this).apply { hint = "Ask Artifi" }
        AlertDialog.Builder(this)
            .setTitle("Ask Artifi")
            .setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Send") { _, _ -> sendPrompt(input.text.toString()) }
            .show()
    }

    private fun sendPrompt(rawText: String) {
        val text = rawText.trim()
        if (text.isEmpty()) return
        val server = serverInput.text.toString().trim().trimEnd('/')
        val workspace = ArtifiStore.activeWorkspace(this)
        fileWorker.execute {
            val result = runCatching {
                val token = ArtifiApi.nativeLogin(server)
                val answer = ArtifiApi.command(server, token, workspace, text)
                answer
            }
            runOnUiThread { showShareResult("Artifi · $workspace", result, text) }
        }
    }

    private fun chooseFile() {
        val picker = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivityForResult(picker, REQUEST_FILE)
    }

    private fun takePhoto() {
        val camera = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
        if (camera.resolveActivity(packageManager) == null) {
            Toast.makeText(this, "No camera app is available", Toast.LENGTH_SHORT).show()
            return
        }
        startActivityForResult(camera, REQUEST_CAMERA)
    }

    private fun handleIncomingIntent(incoming: Intent?) {
        if (incoming == null) return
        when (incoming.action) {
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                val uri = incoming.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                when {
                    uri != null -> uploadUri(uri)
                    !incoming.getStringExtra(Intent.EXTRA_TEXT).isNullOrBlank() -> uploadText(incoming.getStringExtra(Intent.EXTRA_TEXT).orEmpty())
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                @Suppress("DEPRECATION")
                val uris = incoming.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                uris?.firstOrNull()?.let(::uploadUri)
                if ((uris?.size ?: 0) > 1) Toast.makeText(this, "Sending the first selected file", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun uploadUri(uri: Uri) {
        val server = serverInput.text.toString().trim().trimEnd('/')
        fileWorker.execute {
            val result = runCatching {
                val token = ArtifiApi.nativeLogin(server)
                ArtifiApi.shareUri(contentResolver, server, token, uri)
            }
            runOnUiThread { showShareResult("Shared file", result) }
        }
    }

    private fun uploadText(text: String) {
        val server = serverInput.text.toString().trim().trimEnd('/')
        fileWorker.execute {
            val result = runCatching {
                val token = ArtifiApi.nativeLogin(server)
                ArtifiApi.shareText(server, token, text)
            }
            runOnUiThread { showShareResult("Shared text", result) }
        }
    }

    private fun uploadBytes(name: String, mimeType: String, bytes: ByteArray) {
        val server = serverInput.text.toString().trim().trimEnd('/')
        fileWorker.execute {
            val result = runCatching {
                val token = ArtifiApi.nativeLogin(server)
                ArtifiApi.shareBytes(server, token, name, mimeType, bytes)
            }
            runOnUiThread { showShareResult("Camera photo", result) }
        }
    }

    private fun showShareResult(title: String, result: Result<String>, historyQuery: String = title) {
        result.onSuccess { answer ->
            ArtifiStore.addHistory(this, historyQuery, answer, ArtifiStore.activeWorkspace(this))
            AlertDialog.Builder(this).setTitle("Artifi").setMessage(answer).setPositiveButton("Done", null).show()
        }.onFailure { error ->
            Toast.makeText(this, error.message ?: "Could not share with Artifi", Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("System picker and camera return through activity result")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_OVERLAY) {
            if (Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)) startVoiceService()
            else Toast.makeText(this, "Allow Display over other apps to show the floating A", Toast.LENGTH_LONG).show()
            return
        }
        if (resultCode != RESULT_OK || data == null) return
        when (requestCode) {
            REQUEST_FILE -> data.data?.let(::uploadUri)
            REQUEST_CAMERA -> {
                val bitmap = data.extras?.get("data") as? Bitmap
                if (bitmap == null) {
                    Toast.makeText(this, "Camera did not return a photo", Toast.LENGTH_SHORT).show()
                } else {
                    val bytes = ByteArrayOutputStream().use { output ->
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 88, output)
                        output.toByteArray()
                    }
                    uploadBytes("camera-photo.jpg", "image/jpeg", bytes)
                }
            }
        }
    }

    private fun makeButton(title: String, action: () -> Unit) = Button(this).apply {
        text = title
        setOnClickListener { action() }
    }

    private fun matchWidth() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val ACTION_RESUME_VOICE = "com.artifi.mobile.RESUME_VOICE"
        private const val REQUEST_PERMISSIONS = 100
        private const val REQUEST_OVERLAY = 101
        private const val REQUEST_FILE = 102
        private const val REQUEST_CAMERA = 103
    }
}
