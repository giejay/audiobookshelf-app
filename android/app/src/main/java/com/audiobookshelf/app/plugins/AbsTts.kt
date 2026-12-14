package com.audiobookshelf.app.plugins

import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.getcapacitor.JSObject
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.CapacitorPlugin
import java.util.Locale
import java.util.UUID

@CapacitorPlugin(name = "AbsTts")
class AbsTts : Plugin() {
  private val tag = "AbsTts"
  private var tts: TextToSpeech? = null
  private var ttsReady = false
  private var pendingSpeak: (() -> Unit)? = null
  private var pendingFail: ((String) -> Unit)? = null
  @Volatile
  private var lastUtteranceId: String? = null
  private val mainHandler = Handler(Looper.getMainLooper())

  private fun emitState(speaking: Boolean) {
    mainHandler.post {
      val data = JSObject()
      data.put("speaking", speaking)
      notifyListeners("onTtsState", data)
    }
  }

  /** Runs all TTS engine & pending-request mutations on the main thread to avoid cross-thread races. */
  private fun onMain(block: () -> Unit) {
    if (Looper.myLooper() == Looper.getMainLooper()) block()
    else mainHandler.post(block)
  }

  private fun ensureInitialized(onReady: () -> Unit, onFail: (String) -> Unit) {
    if (tts != null && ttsReady) {
      onReady()
      return
    }
    pendingFail?.invoke("Superseded by a newer speech request")
    pendingSpeak = onReady
    pendingFail = onFail
    if (tts != null) return

    tts = TextToSpeech(context) { status ->
      onMain {
        if (status == TextToSpeech.SUCCESS) {
          ttsReady = true
          tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
              emitState(true)
            }

            override fun onDone(utteranceId: String?) {
              if (utteranceId != null && utteranceId == lastUtteranceId) {
                emitState(false)
              }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
              if (utteranceId == null || utteranceId == lastUtteranceId) {
                emitState(false)
              }
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
              Log.e(tag, "TTS error code=$errorCode for $utteranceId")
              if (utteranceId == null || utteranceId == lastUtteranceId) {
                emitState(false)
              }
            }
          })
          val action = pendingSpeak
          pendingSpeak = null
          pendingFail = null
          action?.invoke()
        } else {
          Log.e(tag, "TextToSpeech init failed: status=$status")
          ttsReady = false
          val fail = pendingFail
          pendingSpeak = null
          pendingFail = null
          tts = null
          fail?.invoke("Device text-to-speech is not available")
        }
      }
    }
  }

  private fun splitText(text: String, maxLen: Int): List<String> {
    val cleaned = text.trim()
    if (cleaned.length <= maxLen) return listOf(cleaned)
    val chunks = mutableListOf<String>()
    var pos = 0
    while (pos < cleaned.length) {
      var end = minOf(pos + maxLen, cleaned.length)
      if (end < cleaned.length) {
        val lastPeriod = cleaned.lastIndexOf('.', end)
        val lastSpace = cleaned.lastIndexOf(' ', end)
        val cut = when {
          lastPeriod > pos + maxLen / 2 -> lastPeriod + 1
          lastSpace > pos + maxLen / 2 -> lastSpace
          else -> end
        }
        end = cut
      }
      val part = cleaned.substring(pos, end).trim()
      if (part.isNotEmpty()) chunks.add(part)
      pos = end
    }
    return chunks
  }

  @PluginMethod
  fun speak(call: PluginCall) {
    val text = call.getString("text")?.trim()
    if (text.isNullOrEmpty()) {
      call.reject("text is required")
      return
    }
    val lang = call.getString("lang")?.trim()

    onMain {
      ensureInitialized(
        onReady = {
          val engine = tts
          if (engine == null) {
            call.reject("TextToSpeech not initialized")
            return@ensureInitialized
          }
          if (!lang.isNullOrEmpty()) {
            val locale = Locale.forLanguageTag(lang.replace("_", "-"))
            val res = engine.isLanguageAvailable(locale)
            if (res >= TextToSpeech.LANG_AVAILABLE) {
              engine.language = locale
            }
          }
          val maxLen = minOf(3500, TextToSpeech.getMaxSpeechInputLength())
          val pairs = splitText(text, maxLen).map { chunk -> UUID.randomUUID().toString() to chunk }
          if (pairs.isEmpty()) {
            call.reject("text is required")
            return@ensureInitialized
          }
          engine.stop()
          // Assign lastUtteranceId BEFORE queuing chunks so a fast onDone/onError never misses it
          lastUtteranceId = pairs.last().first
          pairs.forEachIndexed { idx, (id, chunk) ->
            val mode = if (idx == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            engine.speak(chunk, mode, null, id)
          }
          call.resolve()
        },
        onFail = { msg ->
          call.reject(msg)
        }
      )
    }
  }

  @PluginMethod
  fun stop(call: PluginCall) {
    onMain {
      pendingFail?.invoke("Stopped")
      pendingSpeak = null
      pendingFail = null
      lastUtteranceId = null
      tts?.stop()
      emitState(false)
      call.resolve()
    }
  }

  override fun handleOnDestroy() {
    onMain {
      pendingSpeak = null
      pendingFail = null
      lastUtteranceId = null
      tts?.stop()
      tts?.shutdown()
      tts = null
      ttsReady = false
    }
    super.handleOnDestroy()
  }
}
