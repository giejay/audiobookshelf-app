package com.audiobookshelf.app.player

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.core.content.ContextCompat
import com.audiobookshelf.app.data.PlaybackSession
import com.audiobookshelf.app.device.DeviceManager
import com.audiobookshelf.app.plugins.AbsLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Native hands-free Voice / Car Mode controller for Lectern.
 *
 * Lives inside [PlayerNotificationService] so it works completely independently of the
 * Capacitor WebView (including on Android Auto with the phone screen locked).
 *
 * Pipeline:
 *   1. Pause audiobook, save playback state & position, acquire transient audio focus.
 *   2. (Voice Ask) Route mic (Bluetooth SCO if present), play start chime, record 16 kHz mono WAV
 *      with adaptive noise-floor silence detection, release SCO back to A2DP, play stop chime.
 *   3. Call readaloud-worker `/items/:id/voice/ask` or `/items/:id/voice/recap`.
 *   4. Play returned MP3 via [MediaPlayer] (or fall back to on-device [TextToSpeech] when server
 *      TTS is set to "device").
 *   5. Rewind ~4 seconds and resume the audiobook if it was playing.
 */
class VoiceCompanionManager(private val service: PlayerNotificationService) {
  companion object {
    private const val TAG = "VoiceCompanionManager"
    /** Tag for entries in the app's Logs page (AbsLogger), so the flow can be followed on the phone. */
    private const val LOG_TAG = "Lectern"
    private const val SAMPLE_RATE = 16000
    private const val REWIND_ON_RESUME_MS = 4000L
    private const val CALIBRATION_MS = 300L
    private const val NO_SPEECH_TIMEOUT_MS = 6000L
    private const val END_SILENCE_MS = 1600L
    private const val MAX_RECORD_MS = 15000L
    private const val MIN_SPEECH_MS = 250L
    private const val CHUNK_MS = 40
    private const val PROGRESS_POLL_MS = 1000L
    /** Stop polling after this many 404s in a row (a worker without the progress endpoint). */
    private const val PROGRESS_MAX_MISSES = 5
    private const val VOICE_READ_TIMEOUT_SEC = 180L
    /**
     * Android Auto picks up an app's sound by its usage: USAGE_MEDIA goes to the car speakers, while
     * USAGE_ASSISTANT may stay on the phone, where nobody hears it. So speak as media, like the book.
     */
    private const val VOICE_AUDIO_USAGE = AudioAttributes.USAGE_MEDIA
    private const val NO_VOICE_MESSAGE = "This phone could not speak the answer. Check its text-to-speech settings."
  }

  enum class State(val wireName: String) {
    IDLE("idle"),
    LISTENING("listening"),
    THINKING("thinking"),
    SPEAKING("speaking")
  }

  interface Listener {
    fun onStateChanged(state: State, mode: String, detail: String? = null)
    fun onResult(mode: String, transcript: String?, answer: String, language: String)
    fun onError(mode: String, message: String)
  }

  @Volatile
  var listener: Listener? = null

  @Volatile
  private var state: State = State.IDLE

  @Volatile
  private var activeMode: String = ""

  @Volatile
  private var activeCall: Call? = null

  @Volatile
  private var activeMediaPlayer: MediaPlayer? = null

  @Volatile
  private var activeTts: TextToSpeech? = null

  @Volatile
  private var stopRecordingRequested = false

  @Volatile
  private var sessionToken = 0L

  /** `X-Lectern-Status` of the last voice response ("ready" / "preparing"), shown in the car status line. */
  @Volatile
  private var lastServerStatus: String? = null

  /** What the worker's speech-to-text heard for the last Voice Ask, shown on the car screen. */
  @Volatile
  private var lastTranscript: String? = null

  /** When the current voice session started, for elapsed-time log lines. */
  @Volatile
  private var sessionStartMs = 0L

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val mainHandler = Handler(Looper.getMainLooper())
  private val audioManager by lazy {
    service.getSystemService(Context.AUDIO_SERVICE) as AudioManager
  }

  private val httpClient = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .writeTimeout(30, TimeUnit.SECONDS)
    // The worker only answers once the audio is ready; a recap may first summarize several chapters
    .readTimeout(VOICE_READ_TIMEOUT_SEC, TimeUnit.SECONDS)
    .build()

  /** Short timeouts for the progress polls, which must never hold up the real request. */
  private val progressClient = httpClient.newBuilder()
    .connectTimeout(3, TimeUnit.SECONDS)
    .readTimeout(3, TimeUnit.SECONDS)
    .build()

  private var activeJob: Job? = null
  private var focusRequest: AudioFocusRequest? = null
  private val legacyFocusListener = AudioManager.OnAudioFocusChangeListener { /* transient */ }

  fun currentState(): State = state

  fun isActive(): Boolean = state != State.IDLE

  fun isWorkerConfigured(): Boolean = !readWorkerUrl().isNullOrEmpty()

  private fun readPrefFlag(key: String, defaultValue: Boolean): Boolean {
    return try {
      val prefs = service.getSharedPreferences("CapacitorStorage", Context.MODE_PRIVATE)
      val raw = prefs.getString(key, null) ?: return defaultValue
      raw == "true"
    } catch (_: Exception) {
      defaultValue
    }
  }

  fun isAskActionEnabled(): Boolean = isWorkerConfigured() && readPrefFlag("lecternVoiceSttEnabled", true)

  fun isRecapActionEnabled(): Boolean = isWorkerConfigured() && readPrefFlag("lecternRecapEnabled", true)

  fun hasMicPermission(): Boolean {
    return ContextCompat.checkSelfPermission(
      service,
      Manifest.permission.RECORD_AUDIO
    ) == PackageManager.PERMISSION_GRANTED
  }

  fun readWorkerUrl(): String? {
    return try {
      val prefs = service.getSharedPreferences("CapacitorStorage", Context.MODE_PRIVATE)
      prefs.getString("readAlongWorkerUrl", null)?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() }
    } catch (e: Exception) {
      Log.w(TAG, "Failed to read readAlongWorkerUrl", e)
      null
    }
  }

  private fun readAuthToken(session: PlaybackSession?): String {
    val active = DeviceManager.token
    if (active.isNotEmpty()) return active
    val configId = session?.serverConnectionConfigId ?: session?.localLibraryItem?.serverConnectionConfigId
    return DeviceManager.getServerConnectionConfig(configId)?.token ?: ""
  }

  private fun readUiLanguage(): String {
    val configured = DeviceManager.deviceData.deviceSettings?.languageCode
    if (!configured.isNullOrBlank()) return configured.replace("_", "-")
    return Locale.getDefault().toLanguageTag().ifBlank { "en" }
  }

  private fun resolveServerItemId(session: PlaybackSession?): String? {
    val direct = session?.libraryItemId?.takeIf { it.isNotBlank() }
    if (direct != null) return direct
    return session?.localLibraryItem?.libraryItemId?.takeIf { it.isNotBlank() }
  }

  private fun updateState(newState: State, mode: String = activeMode, detail: String? = null) {
    val previous = state
    state = newState
    activeMode = if (newState == State.IDLE) "" else mode
    if (previous != newState) {
      logInfo("state ${previous.wireName} -> ${newState.wireName} (mode=$mode${elapsedSuffix()})")
    }
    listener?.onStateChanged(newState, mode, detail)
    // Independent of the WebView listener: drives the Android Auto / notification status line.
    try {
      service.onVoiceStateChanged(newState, mode, lastServerStatus, lastTranscript)
    } catch (e: Exception) {
      Log.w(TAG, "onVoiceStateChanged failed: ${e.message}")
    }
  }

  private fun reportError(mode: String, message: String) {
    logError("$mode failed: $message${elapsedSuffix()}")
    listener?.onError(mode, message)
    try {
      service.onVoiceError(mode, message)
    } catch (_: Exception) {}
  }

  /** A failure in words that make sense when spoken; OkHttp's own timeout message is just "timeout". */
  private fun describeFailure(e: Exception, fallback: String): String = when (e) {
    is SocketTimeoutException -> "Lectern took too long to answer. Try again in a minute."
    is IOException -> "Could not reach the Lectern server."
    else -> e.message?.takeIf { it.isNotBlank() } ?: fallback
  }

  private fun elapsedSuffix(): String {
    val start = sessionStartMs
    return if (start > 0L) ", ${System.currentTimeMillis() - start} ms" else ""
  }

  private fun logInfo(message: String) {
    try { AbsLogger.info(LOG_TAG, message) } catch (_: Exception) { Log.i(TAG, message) }
  }

  private fun logError(message: String) {
    try { AbsLogger.error(LOG_TAG, message) } catch (_: Exception) { Log.e(TAG, message) }
  }

  /** Worker URL without query string, so log lines don't carry the spoken sentence. */
  private fun redactUrl(url: String): String = url.substringBefore('?')

  /** Stop recording early (e.g., user tapped the mic button again while speaking in-app). */
  fun finishListeningEarly() {
    if (state == State.LISTENING) {
      stopRecordingRequested = true
    }
  }

  /** Immediately cancels any in-progress listening, network call, or spoken playback. */
  fun cancel() {
    Log.d(TAG, "cancel() called (state=$state)")
    if (state != State.IDLE) logInfo("cancel requested (state=${state.wireName}, mode=$activeMode${elapsedSuffix()})")
    sessionToken++
    stopRecordingRequested = true
    try { activeCall?.cancel() } catch (_: Exception) {}
    activeCall = null
    try { activeMediaPlayer?.stop() } catch (_: Exception) {}
    try { activeMediaPlayer?.release() } catch (_: Exception) {}
    activeMediaPlayer = null
    try { activeTts?.stop() } catch (_: Exception) {}
    activeJob?.cancel()
    activeJob = null
    abandonAudioFocus()
    updateState(State.IDLE)
  }

  fun destroy() {
    cancel()
    try { activeTts?.shutdown() } catch (_: Exception) {}
    activeTts = null
    scope.cancel()
  }

  /**
   * Starts a hands-free Voice Ask flow.
   * If already listening, tapping Ask again stops recording early and sends immediately.
   * If thinking or speaking, tapping Ask again cancels cleanly.
   */
  fun startVoiceAsk(
    itemIdOverride: String? = null,
    sentenceOverride: String? = null,
    cfiOverride: String? = null,
    timeSecOverride: Double? = null,
    fractionOverride: Double? = null,
    autoResume: Boolean = true
  ) {
    if (state == State.LISTENING) {
      finishListeningEarly()
      return
    }
    if (state != State.IDLE) {
      cancel()
      return
    }

    stopRecordingRequested = false
    val myToken = ++sessionToken
    sessionStartMs = System.currentTimeMillis()
    lastServerStatus = null
    lastTranscript = null
    logInfo("Voice Ask started")
    activeJob = scope.launch {
      var wasPlaying = false
      var savedTimeMs = 0L
      var focusHeld = false
      var handledError = false
      try {
        val snapshot = capturePlaybackSnapshot(itemIdOverride, sentenceOverride, cfiOverride, timeSecOverride, fractionOverride)
        if (snapshot == null) {
          handledError = true
          speakErrorAndFinish(myToken, "ask", "No audiobook is currently open.", false, 0L)
          return@launch
        }
        wasPlaying = snapshot.wasPlaying
        savedTimeMs = snapshot.currentTimeMs

        val workerUrl = readWorkerUrl()
        val token = readAuthToken(snapshot.session)
        if (workerUrl.isNullOrEmpty() || token.isEmpty()) {
          handledError = true
          logError("ask: worker URL set=${!workerUrl.isNullOrEmpty()}, token present=${token.isNotEmpty()}")
          speakErrorAndFinish(myToken, "ask", "Lectern server is not configured.", autoResume && wasPlaying, savedTimeMs)
          return@launch
        }

        if (!hasMicPermission()) {
          handledError = true
          speakErrorAndFinish(
            myToken,
            "ask",
            "Microphone permission is needed. Open Audiobookshelf settings on your phone to allow microphone access.",
            autoResume && wasPlaying,
            savedTimeMs
          )
          return@launch
        }

        // Pause book before requesting assistant focus
        if (wasPlaying) {
          withContext(Dispatchers.Main) { service.pause() }
        }
        focusHeld = requestAudioFocus()

        // Capture spoken question
        updateState(State.LISTENING, "ask")
        val wavBytes = captureQuestionWav()
        if (wavBytes == null || wavBytes.size <= 44) {
          playErrorChime()
          reportError("ask", "Didn't catch a question.")
          return@launch
        }

        playStopChime()
        updateState(State.THINKING, "ask")

        // Send audio to sidecar
        val uiLang = readUiLanguage()
        val progressId = newProgressId()
        val query = buildPositionQuery(snapshot.sentence, snapshot.cfi, snapshot.timeSec, snapshot.fraction, uiLang) +
          "&progressId=$progressId"
        val url = "$workerUrl/items/${URLEncoder.encode(snapshot.itemId, "UTF-8")}/voice/ask?$query"
        val request = Request.Builder()
          .url(url)
          .header("Authorization", "Bearer $token")
          .header("Accept", "audio/mpeg, application/json")
          .header("Accept-Language", uiLang)
          .post(wavBytes.toRequestBody("audio/wav".toMediaType()))
          .build()

        executeVoiceResponse("ask", request, ProgressTarget(workerUrl, token, progressId, myToken))
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        if (myToken != sessionToken || !currentCoroutineContext().isActive || activeCall?.isCanceled() == true) {
          throw CancellationException("Canceled")
        }
        Log.e(TAG, "Voice Ask failed", e)
        val msg = describeFailure(e, "Sorry, something went wrong.")
        logError("ask exception: ${e.javaClass.simpleName}: ${e.message}")
        reportError("ask", msg)
        try {
          playErrorChime()
          speakOnDevice(msg, readUiLanguage())
        } catch (_: Exception) {}
      } finally {
        if (myToken == sessionToken) {
          activeCall = null
          if (focusHeld) abandonAudioFocus()
          val shouldResume = !handledError && autoResume && wasPlaying && state != State.IDLE
          updateState(State.IDLE)
          if (shouldResume) {
            resumeAudiobookWithRewind(savedTimeMs)
          }
        }
      }
    }
  }

  /**
   * Starts a hands-free Voice Recap flow.
   * If a voice session is already active, cancels it cleanly.
   */
  fun startVoiceRecap(
    itemIdOverride: String? = null,
    sentenceOverride: String? = null,
    cfiOverride: String? = null,
    timeSecOverride: Double? = null,
    fractionOverride: Double? = null,
    length: String = "short",
    autoResume: Boolean = true
  ) {
    if (state != State.IDLE) {
      cancel()
      return
    }

    val myToken = ++sessionToken
    sessionStartMs = System.currentTimeMillis()
    lastServerStatus = null
    lastTranscript = null
    logInfo("Voice Recap started (length=$length)")
    activeJob = scope.launch {
      var wasPlaying = false
      var savedTimeMs = 0L
      var focusHeld = false
      var handledError = false
      try {
        val snapshot = capturePlaybackSnapshot(itemIdOverride, sentenceOverride, cfiOverride, timeSecOverride, fractionOverride)
        if (snapshot == null) {
          handledError = true
          speakErrorAndFinish(myToken, "recap", "No audiobook is currently open.", false, 0L)
          return@launch
        }
        wasPlaying = snapshot.wasPlaying
        savedTimeMs = snapshot.currentTimeMs
        logInfo(
          "recap position: item=${snapshot.itemId} time=${snapshot.timeSec?.let { String.format(Locale.US, "%.1f", it) }}s " +
            "fraction=${snapshot.fraction?.let { String.format(Locale.US, "%.4f", it) }} wasPlaying=$wasPlaying"
        )

        val workerUrl = readWorkerUrl()
        val token = readAuthToken(snapshot.session)
        if (workerUrl.isNullOrEmpty() || token.isEmpty()) {
          handledError = true
          logError("recap: worker URL set=${!workerUrl.isNullOrEmpty()}, token present=${token.isNotEmpty()}")
          speakErrorAndFinish(myToken, "recap", "Lectern server is not configured.", autoResume && wasPlaying, savedTimeMs)
          return@launch
        }

        if (wasPlaying) {
          withContext(Dispatchers.Main) { service.pause() }
        }
        focusHeld = requestAudioFocus()

        playStopChime()
        updateState(State.THINKING, "recap")

        val uiLang = readUiLanguage()
        val progressId = newProgressId()
        val query = buildPositionQuery(snapshot.sentence, snapshot.cfi, snapshot.timeSec, snapshot.fraction, uiLang) +
          "&length=${URLEncoder.encode(length, "UTF-8")}&progressId=$progressId"
        val url = "$workerUrl/items/${URLEncoder.encode(snapshot.itemId, "UTF-8")}/voice/recap?$query"
        val request = Request.Builder()
          .url(url)
          .header("Authorization", "Bearer $token")
          .header("Accept", "audio/mpeg, application/json")
          .header("Accept-Language", uiLang)
          .get()
          .build()

        executeVoiceResponse("recap", request, ProgressTarget(workerUrl, token, progressId, myToken))
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        if (myToken != sessionToken || !currentCoroutineContext().isActive || activeCall?.isCanceled() == true) {
          throw CancellationException("Canceled")
        }
        Log.e(TAG, "Voice Recap failed", e)
        val msg = describeFailure(e, "Sorry, couldn't load recap.")
        logError("recap exception: ${e.javaClass.simpleName}: ${e.message}")
        reportError("recap", msg)
        try {
          playErrorChime()
          speakOnDevice(msg, readUiLanguage())
        } catch (_: Exception) {}
      } finally {
        if (myToken == sessionToken) {
          activeCall = null
          if (focusHeld) abandonAudioFocus()
          val shouldResume = !handledError && autoResume && wasPlaying && state != State.IDLE
          updateState(State.IDLE)
          if (shouldResume) {
            resumeAudiobookWithRewind(savedTimeMs)
          }
        }
      }
    }
  }

  /**
   * Speaks arbitrary text using the sidecar's configured server TTS (`POST /ai/speak`).
   * Used by the in-app Companion Sheet Listen buttons when server TTS (Piper / Kokoro / OpenAI) is enabled.
   */
  fun speakWithServerTts(
    text: String,
    lang: String?,
    onSuccess: () -> Unit,
    onCancelled: () -> Unit = {},
    onError: (String) -> Unit
  ) {
    val clean = text.trim()
    if (clean.isEmpty()) {
      onError("text is required")
      return
    }
    val workerUrl = readWorkerUrl()
    val token = readAuthToken(service.currentPlaybackSession)
    if (workerUrl.isNullOrEmpty() || token.isEmpty()) {
      onError("Server TTS is not configured")
      return
    }

    cancel()
    val myToken = ++sessionToken
    activeJob = scope.launch {
      var focusHeld = false
      try {
        focusHeld = requestAudioFocus()
        updateState(State.SPEAKING, "speak")

        val bodyJson = JSONObject().apply {
          put("text", clean)
          if (!lang.isNullOrBlank()) put("lang", lang)
        }
        val request = Request.Builder()
          .url("$workerUrl/ai/speak")
          .header("Authorization", "Bearer $token")
          .header("Accept", "audio/mpeg")
          .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
          .build()

        val call = httpClient.newCall(request)
        activeCall = call
        val audioBytes = call.execute().use { resp ->
          if (!resp.isSuccessful) {
            val errBody = resp.body?.string().orEmpty()
            val errMsg = parseJsonError(errBody) ?: "Server TTS error (${resp.code})"
            throw IllegalStateException(errMsg)
          }
          resp.body?.bytes() ?: throw IllegalStateException("Empty TTS audio")
        }
        activeCall = null

        onSuccess()
        playMp3Bytes(audioBytes)
      } catch (e: CancellationException) {
        onCancelled()
        throw e
      } catch (e: Exception) {
        if (myToken != sessionToken || !currentCoroutineContext().isActive || activeCall?.isCanceled() == true) {
          onCancelled()
          throw CancellationException("Canceled")
        }
        Log.w(TAG, "speakWithServerTts failed: ${e.message}")
        onError(e.message ?: "Server TTS failed")
      } finally {
        if (myToken == sessionToken) {
          activeCall = null
          if (focusHeld) abandonAudioFocus()
          updateState(State.IDLE)
        }
      }
    }
  }

  private data class ProgressTarget(val workerUrl: String, val token: String, val id: String, val sessionToken: Long)

  private fun newProgressId(): String = UUID.randomUUID().toString().replace("-", "")

  /**
   * Polls the worker's `GET /voice/progress/:id` while the voice request runs and forwards each
   * step (summarizing chapter 2 of 5, writing recap, generating voice, …) to the car status line.
   * Gives up quietly on a worker without that endpoint; the elapsed-time status keeps working.
   */
  private fun startProgressPolling(mode: String, target: ProgressTarget): Job = scope.launch {
    var misses = 0
    var lastKey = ""
    delay(400L) // let the worker register the request first
    while (currentCoroutineContext().isActive && target.sessionToken == sessionToken && state == State.THINKING) {
      try {
        val req = Request.Builder()
          .url("${target.workerUrl}/voice/progress/${target.id}")
          .header("Authorization", "Bearer ${target.token}")
          .header("Accept", "application/json")
          .get()
          .build()
        progressClient.newCall(req).execute().use { resp ->
          when {
            resp.isSuccessful -> {
              misses = 0
              val json = JSONObject(resp.body?.string().orEmpty())
              val step = json.optString("step", "")
              val done = if (json.has("done")) json.optInt("done") else null
              val total = if (json.has("total")) json.optInt("total") else null
              val chapterTitle = json.optString("chapterTitle", "").takeIf { it.isNotBlank() }
              val key = "$step|$done|$total"
              if (key != lastKey && step.isNotEmpty() && target.sessionToken == sessionToken) {
                lastKey = key
                logInfo("$mode: worker step $step${if (total != null) " ${done ?: 0}/$total" else ""}${elapsedSuffix()}")
                try { service.onVoiceProgress(mode, step, done, total, chapterTitle) } catch (_: Exception) {}
              }
              if (step == "done" || step == "error") return@launch
            }
            resp.code == 404 -> {
              misses++
              if (misses >= PROGRESS_MAX_MISSES) {
                logInfo("$mode: worker has no progress for this request, showing elapsed time only")
                return@launch
              }
            }
            else -> misses++
          }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.d(TAG, "progress poll failed: ${e.message}")
      }
      delay(PROGRESS_POLL_MS)
    }
  }

  private suspend fun executeVoiceResponse(mode: String, request: Request, progress: ProgressTarget? = null) {
    val call = httpClient.newCall(request)
    activeCall = call
    val requestStart = System.currentTimeMillis()
    logInfo("$mode: ${request.method} ${redactUrl(request.url.toString())}")
    val poller = progress?.let { startProgressPolling(mode, it) }
    try {
      runVoiceCall(mode, call, requestStart)
    } finally {
      poller?.cancel()
    }
  }

  private suspend fun runVoiceCall(mode: String, call: Call, requestStart: Long) {
    call.execute().use { response ->
      val contentType = response.header("Content-Type").orEmpty().lowercase(Locale.US)
      lastServerStatus = response.header("X-Lectern-Status")
      logInfo(
        "$mode: HTTP ${response.code} in ${System.currentTimeMillis() - requestStart} ms " +
          "(type=${contentType.ifEmpty { "?" }}, status=${lastServerStatus ?: "-"}, tts=${response.header("X-Lectern-Tts") ?: "-"})"
      )
      if (!response.isSuccessful) {
        val raw = response.body?.string().orEmpty()
        val msg = parseJsonError(raw) ?: "Lectern error (${response.code})"
        throw IllegalStateException(msg)
      }

      if (contentType.startsWith("audio/")) {
        val transcript = decodeHeader(response.header("X-Lectern-Transcript"))
        val answer = decodeHeader(response.header("X-Lectern-Answer")).orEmpty()
        val language = response.header("X-Lectern-Language") ?: readUiLanguage()
        val bytes = response.body?.bytes() ?: throw IllegalStateException("Empty voice response")
        activeCall = null
        lastTranscript = transcript?.takeIf { it.isNotBlank() }
        if (mode == "ask") logInfo("ask: heard \"${transcript.orEmpty().take(200)}\"")
        logInfo("$mode: received ${bytes.size / 1024} KB audio after ${System.currentTimeMillis() - requestStart} ms, answer ${answer.length} chars")

        listener?.onResult(mode, transcript, answer, language)
        updateState(State.SPEAKING, mode, answer)
        if (!playMp3Bytes(bytes) && answer.isNotBlank()) {
          logInfo("$mode: couldn't play the server audio, speaking with the phone's voice instead")
          if (!speakOnDevice(answer, language)) throw IllegalStateException(NO_VOICE_MESSAGE)
        }
      } else {
        // Server returned JSON (e.g. TTS is configured to "device"): speak text with Android TTS
        val raw = response.body?.string().orEmpty()
        activeCall = null
        val json = JSONObject(raw)
        if (lastServerStatus == null) lastServerStatus = json.optString("status", "").takeIf { it.isNotEmpty() }
        logInfo("$mode: JSON answer (device TTS), reason=${json.optString("ttsFallbackReason", "").ifEmpty { "-" }}")
        val transcript = json.optString("transcript", "").takeIf { it.isNotEmpty() }
        lastTranscript = transcript
        if (mode == "ask") logInfo("ask: heard \"${transcript.orEmpty().take(200)}\"")
        val answer = json.optString("answer", "").ifEmpty { json.optString("text", "") }
        val language = json.optString("language", readUiLanguage())
        if (answer.isBlank()) throw IllegalStateException("Lectern returned an empty answer")

        listener?.onResult(mode, transcript, answer, language)
        updateState(State.SPEAKING, mode, answer)
        if (!speakOnDevice(answer, language)) throw IllegalStateException(NO_VOICE_MESSAGE)
      }
      logInfo("$mode: finished speaking${elapsedSuffix()}")
    }
  }

  private suspend fun speakErrorAndFinish(myToken: Long, mode: String, message: String, resume: Boolean, savedTimeMs: Long) {
    reportError(mode, message)
    val focusHeld = requestAudioFocus()
    try {
      playErrorChime()
      updateState(State.SPEAKING, mode, message)
      speakOnDevice(message, readUiLanguage())
    } catch (_: Exception) {
    } finally {
      if (myToken == sessionToken) {
        if (focusHeld) abandonAudioFocus()
        updateState(State.IDLE)
        if (resume) resumeAudiobookWithRewind(savedTimeMs)
      }
    }
  }

  private data class PlaybackSnapshot(
    val session: PlaybackSession?,
    val itemId: String,
    val wasPlaying: Boolean,
    val currentTimeMs: Long,
    val sentence: String?,
    val cfi: String?,
    val timeSec: Double?,
    val fraction: Double?
  )

  private suspend fun capturePlaybackSnapshot(
    itemIdOverride: String?,
    sentenceOverride: String?,
    cfiOverride: String?,
    timeSecOverride: Double?,
    fractionOverride: Double?
  ): PlaybackSnapshot? = withContext(Dispatchers.Main) {
    val session = service.currentPlaybackSession
    val itemId = itemIdOverride?.takeIf { it.isNotBlank() } ?: resolveServerItemId(session) ?: return@withContext null
    val wasPlaying = try { service.currentPlayer.isPlaying } catch (_: Exception) { false }
    val currentTimeMs = try { service.getCurrentTime() } catch (_: Exception) { 0L }
    val durationMs = try { service.getDuration() } catch (_: Exception) { 0L }
    val cleanSentence = sentenceOverride?.takeIf { it.isNotBlank() }
    val cleanCfi = cfiOverride?.takeIf { it.isNotBlank() }
    val hasExplicitPos = cleanSentence != null || cleanCfi != null || timeSecOverride != null || fractionOverride != null
    val timeSec = if (hasExplicitPos) {
      timeSecOverride
    } else {
      if (currentTimeMs > 0L) currentTimeMs / 1000.0 else null
    }
    val fraction = if (hasExplicitPos) {
      fractionOverride?.coerceIn(0.0, 1.0)
    } else if (durationMs > 0L) {
      (currentTimeMs.toDouble() / durationMs.toDouble()).coerceIn(0.0, 1.0)
    } else null
    PlaybackSnapshot(session, itemId, wasPlaying, currentTimeMs, cleanSentence, cleanCfi, timeSec, fraction)
  }

  private suspend fun resumeAudiobookWithRewind(savedTimeMs: Long) {
    withContext(Dispatchers.Main) {
      try {
        val targetMs = max(0L, savedTimeMs - REWIND_ON_RESUME_MS)
        service.seekPlayer(targetMs)
        service.play()
      } catch (e: Exception) {
        Log.w(TAG, "Failed to resume audiobook after voice session", e)
      }
    }
  }

  private fun buildPositionQuery(sentence: String?, cfi: String?, timeSec: Double?, fraction: Double?, lang: String): String {
    val parts = mutableListOf<String>()
    if (!sentence.isNullOrBlank()) {
      parts.add("sentence=${URLEncoder.encode(sentence, "UTF-8")}")
    }
    if (!cfi.isNullOrBlank()) {
      parts.add("cfi=${URLEncoder.encode(cfi, "UTF-8")}")
    }
    if (timeSec != null && timeSec >= 0.0) {
      parts.add("time=${String.format(Locale.US, "%.2f", timeSec)}")
    }
    if (fraction != null && fraction in 0.0..1.0) {
      parts.add("fraction=${String.format(Locale.US, "%.5f", fraction)}")
    }
    if (lang.isNotBlank()) {
      parts.add("lang=${URLEncoder.encode(lang, "UTF-8")}")
    }
    return parts.joinToString("&")
  }

  private fun decodeHeader(raw: String?): String? {
    if (raw.isNullOrEmpty()) return null
    return try {
      URLDecoder.decode(raw, "UTF-8")
    } catch (_: Exception) {
      raw
    }
  }

  private fun parseJsonError(raw: String): String? {
    if (raw.isBlank()) return null
    return try {
      JSONObject(raw).optString("error", "").takeIf { it.isNotBlank() }
    } catch (_: Exception) {
      null
    }
  }

  // --- Foreground service microphone type helper (Android 11+ / 14+) ---

  private fun setMicrophoneForegroundType(enabled: Boolean) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
    val notification = PlayerNotificationListener.lastNotification ?: return
    val notificationId = PlayerNotificationListener.lastNotificationId
    if (notificationId == 0 || !PlayerNotificationListener.isForegroundService) return
    try {
      val type = if (enabled) {
        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
      } else {
        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
      }
      service.startForeground(notificationId, notification, type)
    } catch (e: Exception) {
      Log.w(TAG, "Could not update foregroundServiceType (mic=$enabled): ${e.message}")
    }
  }

  // --- Bluetooth SCO routing ---

  private data class BtMicState(val enabled: Boolean, val previousMode: Int)

  @Suppress("DEPRECATION")
  private suspend fun enableBluetoothMicIfAvailable(): BtMicState {
    val prevMode = try { audioManager.mode } catch (_: Exception) { AudioManager.MODE_NORMAL }
    return try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val btDevice = audioManager.availableCommunicationDevices.firstOrNull {
          it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
        }
        if (btDevice != null) {
          audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
          val ok = audioManager.setCommunicationDevice(btDevice)
          if (ok) {
            delay(250)
            BtMicState(true, prevMode)
          } else {
            audioManager.mode = prevMode
            BtMicState(false, prevMode)
          }
        } else {
          BtMicState(false, prevMode)
        }
      } else {
        if (audioManager.isBluetoothScoAvailableOffCall && audioManager.isBluetoothA2dpOn) {
          audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
          audioManager.startBluetoothSco()
          audioManager.isBluetoothScoOn = true
          delay(350)
          BtMicState(true, prevMode)
        } else {
          BtMicState(false, prevMode)
        }
      }
    } catch (e: Exception) {
      Log.w(TAG, "Bluetooth mic routing skipped: ${e.message}")
      try { audioManager.mode = prevMode } catch (_: Exception) {}
      BtMicState(false, prevMode)
    }
  }

  @Suppress("DEPRECATION")
  private suspend fun disableBluetoothMic(btState: BtMicState) {
    if (!btState.enabled) return
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        audioManager.clearCommunicationDevice()
      } else {
        audioManager.isBluetoothScoOn = false
        audioManager.stopBluetoothSco()
      }
      audioManager.mode = btState.previousMode
      // Give Bluetooth stack a moment to switch back from HFP to A2DP before TTS playback
      delay(220)
    } catch (e: Exception) {
      Log.w(TAG, "Bluetooth mic teardown warning: ${e.message}")
    }
  }

  // --- AudioRecord capture with adaptive silence detection ---

  @SuppressLint("MissingPermission")
  private suspend fun captureQuestionWav(): ByteArray? {
    setMicrophoneForegroundType(true)
    val btState = enableBluetoothMicIfAvailable()
    var recorder: AudioRecord? = null

    try {
      // Play ready chime right before opening the mic so it isn't recorded
      playStartChime()

      val minBuf = AudioRecord.getMinBufferSize(
        SAMPLE_RATE,
        AudioFormat.CHANNEL_IN_MONO,
        AudioFormat.ENCODING_PCM_16BIT
      )
      if (minBuf <= 0) throw IllegalStateException("Microphone is unavailable")

      val bufferSize = max(minBuf * 2, SAMPLE_RATE * 2) // at least 1 second ring buffer
      recorder = createAudioRecord(bufferSize)
        ?: throw IllegalStateException("Could not open microphone")

      val pcmOut = ByteArrayOutputStream(SAMPLE_RATE * 2 * 6)
      val chunkSamples = (SAMPLE_RATE * CHUNK_MS) / 1000 // 640 samples = 40 ms
      val sampleBuf = ShortArray(chunkSamples)
      val byteBuf = ByteArray(chunkSamples * 2)

      recorder.startRecording()
      val startMs = System.currentTimeMillis()
      var noiseSamples = 0
      var noiseRmsSum = 0.0
      var noiseFloor = 300.0
      var speechDetected = false
      var speechStartMs = 0L
      var lastVoiceMs = startMs

      while (currentCoroutineContext().isActive && !stopRecordingRequested) {
        val read = recorder.read(sampleBuf, 0, sampleBuf.size)
        if (read < 0) break
        if (read == 0) continue

        // Write little-endian 16-bit PCM
        for (i in 0 until read) {
          val s = sampleBuf[i].toInt()
          byteBuf[i * 2] = (s and 0xFF).toByte()
          byteBuf[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
        }
        pcmOut.write(byteBuf, 0, read * 2)

        val rms = computeRms(sampleBuf, read)
        val now = System.currentTimeMillis()
        val elapsed = now - startMs

        if (elapsed <= CALIBRATION_MS) {
          noiseRmsSum += rms
          noiseSamples++
          if (noiseSamples > 0) noiseFloor = noiseRmsSum / noiseSamples
        } else {
          val threshold = max(650.0, noiseFloor * 2.4)
          if (rms >= threshold) {
            if (!speechDetected) {
              speechDetected = true
              speechStartMs = now
            }
            lastVoiceMs = now
          } else if (!speechDetected) {
            // Gently track ambient car noise while waiting for speech
            noiseFloor = noiseFloor * 0.92 + rms * 0.08
          }

          if (speechDetected && (now - speechStartMs) >= MIN_SPEECH_MS && (now - lastVoiceMs) >= END_SILENCE_MS) {
            Log.d(TAG, "Silence detected after speech (${elapsed}ms)")
            break
          }
          if (!speechDetected && elapsed >= NO_SPEECH_TIMEOUT_MS) {
            Log.d(TAG, "No speech detected within ${NO_SPEECH_TIMEOUT_MS}ms")
            return null
          }
        }

        if (elapsed >= MAX_RECORD_MS) {
          Log.d(TAG, "Max recording duration reached (${MAX_RECORD_MS}ms)")
          break
        }
      }

      val pcmBytes = pcmOut.toByteArray()
      if (!speechDetected && !stopRecordingRequested) return null
      if (pcmBytes.size < SAMPLE_RATE / 2) return null // < 0.25s audio
      return wrapPcmAsWav(pcmBytes, SAMPLE_RATE, 1, 16)
    } finally {
      try { recorder?.stop() } catch (_: Exception) {}
      try { recorder?.release() } catch (_: Exception) {}
      withContext(NonCancellable) {
        disableBluetoothMic(btState)
        setMicrophoneForegroundType(false)
      }
    }
  }

  @SuppressLint("MissingPermission")
  private fun createAudioRecord(bufferSize: Int): AudioRecord? {
    val sources = intArrayOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)
    for (src in sources) {
      try {
        val rec = AudioRecord(
          src,
          SAMPLE_RATE,
          AudioFormat.CHANNEL_IN_MONO,
          AudioFormat.ENCODING_PCM_16BIT,
          bufferSize
        )
        if (rec.state == AudioRecord.STATE_INITIALIZED) return rec
        rec.release()
      } catch (e: Exception) {
        Log.w(TAG, "AudioRecord init failed for source=$src: ${e.message}")
      }
    }
    return null
  }

  private fun computeRms(samples: ShortArray, count: Int): Double {
    var sum = 0.0
    for (i in 0 until count) {
      val v = samples[i].toDouble()
      sum += v * v
    }
    return sqrt(sum / max(1, count))
  }

  private fun wrapPcmAsWav(pcm: ByteArray, sampleRate: Int, channels: Int, bitsPerSample: Int): ByteArray {
    val byteRate = sampleRate * channels * (bitsPerSample / 8)
    val blockAlign = channels * (bitsPerSample / 8)
    val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
    header.put("RIFF".toByteArray(Charsets.US_ASCII))
    header.putInt(36 + pcm.size)
    header.put("WAVE".toByteArray(Charsets.US_ASCII))
    header.put("fmt ".toByteArray(Charsets.US_ASCII))
    header.putInt(16)
    header.putShort(1) // PCM
    header.putShort(channels.toShort())
    header.putInt(sampleRate)
    header.putInt(byteRate)
    header.putShort(blockAlign.toShort())
    header.putShort(bitsPerSample.toShort())
    header.put("data".toByteArray(Charsets.US_ASCII))
    header.putInt(pcm.size)
    val out = ByteArray(44 + pcm.size)
    System.arraycopy(header.array(), 0, out, 0, 44)
    System.arraycopy(pcm, 0, out, 44, pcm.size)
    return out
  }

  // --- Audio playback (MP3 from server TTS & on-device TTS fallback) ---

  /** Plays [bytes] to the end. Returns false when it could not be played. */
  private suspend fun playMp3Bytes(bytes: ByteArray): Boolean {
    val tempFile = File(service.cacheDir, "lectern_voice_${System.currentTimeMillis()}.mp3")
    tempFile.writeBytes(bytes)
    return try {
      suspendCancellableCoroutine<Boolean> { cont ->
        val mp = MediaPlayer()
        activeMediaPlayer = mp
        mp.setAudioAttributes(
          AudioAttributes.Builder()
            .setUsage(VOICE_AUDIO_USAGE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        )
        mp.setOnCompletionListener {
          activeMediaPlayer = null
          try { mp.release() } catch (_: Exception) {}
          if (cont.isActive) cont.resume(true)
        }
        mp.setOnErrorListener { _, what, extra ->
          Log.e(TAG, "MediaPlayer error what=$what extra=$extra")
          logError("MediaPlayer error what=$what extra=$extra")
          activeMediaPlayer = null
          try { mp.release() } catch (_: Exception) {}
          if (cont.isActive) cont.resume(false)
          true
        }
        cont.invokeOnCancellation {
          activeMediaPlayer = null
          try { mp.stop() } catch (_: Exception) {}
          try { mp.release() } catch (_: Exception) {}
        }
        try {
          mp.setDataSource(tempFile.absolutePath)
          mp.prepare()
          mp.start()
          logInfo("playing voice audio (${mp.duration} ms)")
        } catch (e: Exception) {
          logError("couldn't play voice audio: ${e.javaClass.simpleName}: ${e.message}")
          activeMediaPlayer = null
          try { mp.release() } catch (_: Exception) {}
          if (cont.isActive) cont.resume(false)
        }
      }
    } finally {
      try { tempFile.delete() } catch (_: Exception) {}
    }
  }

  /** Speaks [text] with the phone's own voice. Returns false when the phone could not speak it. */
  private suspend fun speakOnDevice(text: String, language: String): Boolean {
    val clean = text.trim()
    if (clean.isEmpty()) return false
    return suspendCancellableCoroutine<Boolean> { cont ->
      mainHandler.post {
        try { activeTts?.stop() } catch (_: Exception) {}
        try { activeTts?.shutdown() } catch (_: Exception) {}

        var engine: TextToSpeech? = null
        engine = TextToSpeech(service) { status ->
          if (status != TextToSpeech.SUCCESS) {
            logError("device TTS could not start (status=$status)")
            if (cont.isActive) cont.resume(false)
            return@TextToSpeech
          }
          val tts = engine ?: return@TextToSpeech
          val locale = Locale.forLanguageTag(language.replace("_", "-"))
          if (tts.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE) {
            tts.language = locale
          }
          tts.setAudioAttributes(
            AudioAttributes.Builder()
              .setUsage(VOICE_AUDIO_USAGE)
              .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
              .build()
          )
          val maxLen = minOf(3500, TextToSpeech.getMaxSpeechInputLength())
          val chunks = splitForTts(clean, maxLen)
          val lastId = UUID.randomUUID().toString()
          tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
              if (utteranceId == lastId && cont.isActive) cont.resume(true)
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
              logError("device TTS failed")
              if (cont.isActive) cont.resume(false)
            }
            override fun onError(utteranceId: String?, errorCode: Int) {
              logError("device TTS failed (code=$errorCode)")
              if (cont.isActive) cont.resume(false)
            }
          })
          chunks.forEachIndexed { idx, chunk ->
            val id = if (idx == chunks.lastIndex) lastId else UUID.randomUUID().toString()
            val mode = if (idx == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            if (tts.speak(chunk, mode, null, id) != TextToSpeech.SUCCESS) {
              logError("device TTS refused to speak")
              if (cont.isActive) cont.resume(false)
            }
          }
        }
        activeTts = engine
        cont.invokeOnCancellation {
          mainHandler.post {
            try { engine?.stop() } catch (_: Exception) {}
          }
        }
      }
    }
  }

  private fun splitForTts(text: String, maxLen: Int): List<String> {
    if (text.length <= maxLen) return listOf(text)
    val chunks = mutableListOf<String>()
    var pos = 0
    while (pos < text.length) {
      var end = minOf(pos + maxLen, text.length)
      if (end < text.length) {
        val dot = text.lastIndexOf('.', end)
        val space = text.lastIndexOf(' ', end)
        end = when {
          dot > pos + maxLen / 2 -> dot + 1
          space > pos + maxLen / 2 -> space
          else -> end
        }
      }
      val part = text.substring(pos, end).trim()
      if (part.isNotEmpty()) chunks.add(part)
      pos = end
    }
    return chunks
  }

  // --- Subtle synthesized audio chimes ---

  private suspend fun playStartChime() {
    playToneSequence(listOf(520.0 to 75, 740.0 to 90))
  }

  private suspend fun playStopChime() {
    playToneSequence(listOf(440.0 to 85))
  }

  private suspend fun playErrorChime() {
    playToneSequence(listOf(420.0 to 90, 300.0 to 120))
  }

  private suspend fun playToneSequence(notes: List<Pair<Double, Int>>) {
    try {
      val rate = 22050
      val totalSamples = notes.sumOf { (rate * it.second) / 1000 }
      val pcm = ShortArray(totalSamples)
      var offset = 0
      for ((freq, durationMs) in notes) {
        val count = (rate * durationMs) / 1000
        val fadeSamples = minOf(count / 4, 220)
        for (i in 0 until count) {
          val env = when {
            i < fadeSamples -> i.toDouble() / fadeSamples
            i > count - fadeSamples -> (count - i).toDouble() / fadeSamples
            else -> 1.0
          }
          val sample = sin(2.0 * PI * freq * i / rate) * env * 0.22 * Short.MAX_VALUE
          pcm[offset + i] = sample.toInt().toShort()
        }
        offset += count
      }
      val attrs = AudioAttributes.Builder()
        .setUsage(VOICE_AUDIO_USAGE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()
      val format = AudioFormat.Builder()
        .setSampleRate(rate)
        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
        .build()
      val track = AudioTrack.Builder()
        .setAudioAttributes(attrs)
        .setAudioFormat(format)
        .setBufferSizeInBytes(pcm.size * 2)
        .setTransferMode(AudioTrack.MODE_STATIC)
        .build()
      try {
        track.write(pcm, 0, pcm.size)
        track.play()
        val totalMs = notes.sumOf { it.second }.toLong() + 30L
        delay(totalMs)
      } finally {
        try { track.stop() } catch (_: Exception) {}
        try { track.release() } catch (_: Exception) {}
      }
    } catch (e: Exception) {
      Log.w(TAG, "Chime skipped: ${e.message}")
    }
  }

  // --- Audio focus helpers ---

  @Suppress("DEPRECATION")
  private fun requestAudioFocus(): Boolean {
    return try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
          .setAudioAttributes(
            AudioAttributes.Builder()
              .setUsage(VOICE_AUDIO_USAGE)
              .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
              .build()
          )
          .setOnAudioFocusChangeListener(legacyFocusListener)
          .build()
        focusRequest = req
        audioManager.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
      } else {
        audioManager.requestAudioFocus(
          legacyFocusListener,
          AudioManager.STREAM_MUSIC,
          AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
        ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
      }
    } catch (e: Exception) {
      Log.w(TAG, "Audio focus request failed: ${e.message}")
      false
    }
  }

  @Suppress("DEPRECATION")
  private fun abandonAudioFocus() {
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        focusRequest = null
      } else {
        audioManager.abandonAudioFocus(legacyFocusListener)
      }
    } catch (_: Exception) {}
  }
}
