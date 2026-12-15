package com.artifi.mobile

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import java.util.Locale
import java.util.concurrent.Executors

class FloatingWakeService : Service() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val network = Executors.newSingleThreadExecutor()
    private val preferences by lazy { getSharedPreferences("artifi", MODE_PRIVATE) }
    private var serverUrl = "http://127.0.0.1:8080"
    private var bearerToken: String? = null
    private var recognizer: SpeechRecognizer? = null
    private var textToSpeech: TextToSpeech? = null
    private var windowManager: WindowManager? = null
    private var bubble: TextView? = null
    private var listening = false
    private var speaking = false
    private var busy = false
    private var sleeping = false
    private var destroyed = false
    private var recognitionActive = false

    private val restartListening = Runnable { startRecognition() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            preferences.edit().putBoolean("start_after_reboot", false).apply()
            stopSelf()
            return START_NOT_STICKY
        }
        serverUrl = intent?.getStringExtra(EXTRA_SERVER)
            ?: preferences.getString("server", serverUrl)
            ?: serverUrl
        startForegroundCompat()
        showFloatingBubble()
        listening = true
        textToSpeech = TextToSpeech(this) { result ->
            if (result == TextToSpeech.SUCCESS) {
                textToSpeech?.language = Locale.getDefault()
                textToSpeech?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = Unit
                    override fun onDone(utteranceId: String?) {
                        mainHandler.post {
                            speaking = false
                            scheduleRecognition(400)
                        }
                    }
                    @Deprecated("Required by TextToSpeech listener")
                    override fun onError(utteranceId: String?) {
                        mainHandler.post {
                            speaking = false
                            scheduleRecognition(500)
                        }
                    }
                })
            }
        }
        network.execute {
            bearerToken = runCatching { ArtifiApi.nativeLogin(serverUrl) }.getOrNull()
            mainHandler.post {
                if (bearerToken == null) {
                    updateNotification("Artifi server unavailable. Keep its local server running.")
                } else {
                    startRecognition()
                }
            }
        }
        return START_STICKY
    }

    private fun startForegroundCompat() {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Artifi voice", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val stopIntent = Intent(this, FloatingWakeService::class.java).setAction(ACTION_STOP)
        val stopPending = PendingIntent.getService(
            this, 2, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openPending = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Artifi voice is active")
            .setContentText("Say ‘sleep’ or ‘Artifi wake up’. Tap Stop to disable the microphone.")
            .setContentIntent(openPending)
            .setOngoing(true)
            .addAction(0, "Stop", stopPending)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(1, notification)
        }
    }

    private fun updateNotification(message: String) {
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Artifi voice")
            .setContentText(message)
            .setOngoing(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(1, notification)
    }

    private fun showFloatingBubble() {
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) return
        if (bubble != null) return
        val view = TextView(this).apply {
            text = "A"
            textSize = 25f
            gravity = Gravity.CENTER
            contentDescription = "Artifi floating voice assistant"
            setTextColor(0xFFF2F1E8.toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFF123A35.toInt())
                setStroke(2, 0xFF9BE2C7.toInt())
            }
            elevation = dp(6).toFloat()
            setOnClickListener { openArtifi() }
        }
        val params = WindowManager.LayoutParams(
            dp(58), dp(58),
            if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(14)
            y = dp(190)
        }
        try {
            windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
            windowManager?.addView(view, params)
            bubble = view
        } catch (_: SecurityException) {
            updateNotification("Allow Display over other apps to show the floating A.")
        } catch (_: Exception) {
            updateNotification("Floating A could not be displayed on this device.")
        }
    }

    private fun openArtifi() {
        try {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            updateNotification("Artifi could not be opened.")
        }
    }

    private fun startRecognition() {
        if (destroyed || !listening || speaking || busy || recognitionActive) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            updateNotification("No speech recognition service is installed.")
            return
        }
        if (recognizer == null) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: android.os.Bundle?) { recognitionActive = true }
                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() = Unit
                    override fun onEvent(eventType: Int, params: android.os.Bundle?) = Unit
                    override fun onPartialResults(partialResults: android.os.Bundle?) = Unit
                    override fun onError(error: Int) {
                        recognitionActive = false
                        scheduleRecognition(if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 1200 else 600)
                    }
                    override fun onResults(results: android.os.Bundle?) {
                        recognitionActive = false
                        val phrase = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull().orEmpty()
                        if (phrase.isBlank()) scheduleRecognition(500) else processPhrase(phrase)
                    }
                })
            }
        }
        val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        }
        try {
            recognitionActive = true
            recognizer?.startListening(request)
        } catch (_: Exception) {
            recognitionActive = false
            scheduleRecognition(1000)
        }
    }

    private fun scheduleRecognition(delayMs: Long) {
        mainHandler.removeCallbacks(restartListening)
        if (listening && !speaking && !busy && !destroyed) mainHandler.postDelayed(restartListening, delayMs)
    }

    private fun processPhrase(phrase: String) {
        val text = phrase.trim()
        val normalized = text.lowercase(Locale.ROOT)
        if ((normalized.contains("artifi") && normalized.contains("wake up")) || normalized == "wake up") {
            sleeping = false
            speak("Artifi is awake.")
            return
        }
        if (normalized == "sleep" || normalized.contains("go to sleep") || normalized.contains("artifi sleep")) {
            sleeping = true
            speak("Sleeping. Say Artifi wake up when you need me.")
            return
        }
        if (sleeping) {
            scheduleRecognition(450)
            return
        }
        if (normalized.contains("open youtube") || normalized.contains("launch youtube")) {
            openExternal("https://www.youtube.com/", "com.google.android.youtube")
            scheduleRecognition(1400)
            return
        }
        if (normalized.contains("open google") || normalized.contains("launch google")) {
            openExternal("https://www.google.com/", "com.android.chrome")
            scheduleRecognition(1400)
            return
        }
        sendCommand(text)
    }

    private fun openExternal(url: String, packageName: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .setPackage(packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        } catch (_: Exception) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {
                speak("I could not open that app.")
            }
        }
    }

    private fun sendCommand(text: String) {
        busy = true
        network.execute {
            try {
                if (bearerToken == null) bearerToken = ArtifiApi.nativeLogin(serverUrl)
                val token = bearerToken ?: throw IllegalStateException("Artifi server is offline")
                val workspace = ArtifiStore.activeWorkspace(this)
                val answer = ArtifiApi.command(serverUrl, token, workspace, text)
                ArtifiStore.addHistory(this, text, answer, workspace)
                mainHandler.post {
                    busy = false
                    speak(answer)
                }
            } catch (error: Exception) {
                mainHandler.post {
                    busy = false
                    speak(error.message ?: "Artifi could not connect.")
                }
            }
        }
    }

    private fun speak(message: String) {
        recognitionActive = false
        try { recognizer?.cancel() } catch (_: Exception) { }
        val tts = textToSpeech
        if (tts == null || tts.isSpeaking) {
            scheduleRecognition(900)
            return
        }
        speaking = true
        tts.speak(message, TextToSpeech.QUEUE_FLUSH, null, "artifi-${System.currentTimeMillis()}")
        mainHandler.postDelayed({
            if (speaking) {
                speaking = false
                scheduleRecognition(500)
            }
        }, (message.length * 65L).coerceIn(1200L, 12000L))
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        destroyed = true
        listening = false
        mainHandler.removeCallbacksAndMessages(null)
        try { recognizer?.destroy() } catch (_: Exception) { }
        recognizer = null
        try { windowManager?.removeView(bubble) } catch (_: Exception) { }
        bubble = null
        textToSpeech?.stop()
        textToSpeech?.shutdown()
        network.shutdownNow()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_SERVER = "server_url"
        const val ACTION_STOP = "com.artifi.mobile.STOP"
        private const val CHANNEL_ID = "artifi_voice"
    }
}
