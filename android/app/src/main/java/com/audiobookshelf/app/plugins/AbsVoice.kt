package com.audiobookshelf.app.plugins

import android.Manifest
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.audiobookshelf.app.MainActivity
import com.audiobookshelf.app.player.VoiceCompanionManager
import com.getcapacitor.JSObject
import com.getcapacitor.PermissionState
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.CapacitorPlugin
import com.getcapacitor.annotation.Permission
import com.getcapacitor.annotation.PermissionCallback

@CapacitorPlugin(
  name = "AbsVoice",
  permissions = [
    Permission(
      alias = "microphone",
      strings = [Manifest.permission.RECORD_AUDIO]
    )
  ]
)
class AbsVoice : Plugin() {
  private val mainHandler = Handler(Looper.getMainLooper())
  private var listenerBound = false

  private fun getManager(): VoiceCompanionManager? {
    val act = activity as? MainActivity ?: return null
    if (!act.isPlayerNotificationServiceInitialized()) return null
    val mgr = act.foregroundService.voiceCompanionManager
    if (!listenerBound) {
      listenerBound = true
      mgr.listener = object : VoiceCompanionManager.Listener {
        override fun onStateChanged(state: VoiceCompanionManager.State, mode: String, detail: String?) {
          mainHandler.post {
            val data = JSObject()
            data.put("state", state.wireName)
            data.put("mode", mode)
            if (detail != null) data.put("detail", detail)
            notifyListeners("onVoiceState", data)
          }
        }

        override fun onResult(mode: String, transcript: String?, answer: String, language: String) {
          mainHandler.post {
            val data = JSObject()
            data.put("mode", mode)
            if (transcript != null) data.put("transcript", transcript)
            data.put("answer", answer)
            data.put("language", language)
            notifyListeners("onVoiceResult", data)
          }
        }

        override fun onError(mode: String, message: String) {
          mainHandler.post {
            val data = JSObject()
            data.put("mode", mode)
            data.put("message", message)
            notifyListeners("onVoiceError", data)
          }
        }
      }
    }
    return mgr
  }

  private fun isMicGranted(): Boolean {
    return ContextCompat.checkSelfPermission(
      context,
      Manifest.permission.RECORD_AUDIO
    ) == PackageManager.PERMISSION_GRANTED
  }

  @PluginMethod
  fun checkMicPermission(call: PluginCall) {
    val ret = JSObject()
    ret.put("granted", isMicGranted())
    call.resolve(ret)
  }

  @PluginMethod
  fun requestMicPermission(call: PluginCall) {
    if (isMicGranted()) {
      val ret = JSObject()
      ret.put("granted", true)
      call.resolve(ret)
      return
    }
    requestPermissionForAlias("microphone", call, "micPermissionCallback")
  }

  @PermissionCallback
  private fun micPermissionCallback(call: PluginCall) {
    val granted = getPermissionState("microphone") == PermissionState.GRANTED || isMicGranted()
    val ret = JSObject()
    ret.put("granted", granted)
    call.resolve(ret)
  }

  @PluginMethod
  fun getState(call: PluginCall) {
    val mgr = getManager()
    val ret = JSObject()
    ret.put("state", mgr?.currentState()?.wireName ?: "idle")
    ret.put("micGranted", isMicGranted())
    call.resolve(ret)
  }

  @PluginMethod
  fun startVoiceAsk(call: PluginCall) {
    val mgr = getManager()
    if (mgr == null) {
      call.reject("Audio service is not ready")
      return
    }
    val itemId = call.getString("itemId")?.takeIf { it.isNotBlank() }
    val sentence = call.getString("sentence")?.takeIf { it.isNotBlank() }
    val cfi = call.getString("cfi")?.takeIf { it.isNotBlank() }
    val time = call.getDouble("time")
    val fraction = call.getDouble("fraction")
    val autoResume = call.getBoolean("autoResume", true) ?: true
    mgr.startVoiceAsk(
      itemIdOverride = itemId,
      sentenceOverride = sentence,
      cfiOverride = cfi,
      timeSecOverride = time,
      fractionOverride = fraction,
      autoResume = autoResume
    )
    call.resolve()
  }

  @PluginMethod
  fun startVoiceRecap(call: PluginCall) {
    val mgr = getManager()
    if (mgr == null) {
      call.reject("Audio service is not ready")
      return
    }
    val itemId = call.getString("itemId")?.takeIf { it.isNotBlank() }
    val sentence = call.getString("sentence")?.takeIf { it.isNotBlank() }
    val cfi = call.getString("cfi")?.takeIf { it.isNotBlank() }
    val time = call.getDouble("time")
    val fraction = call.getDouble("fraction")
    val length = call.getString("length") ?: "short"
    val autoResume = call.getBoolean("autoResume", true) ?: true
    mgr.startVoiceRecap(
      itemIdOverride = itemId,
      sentenceOverride = sentence,
      cfiOverride = cfi,
      timeSecOverride = time,
      fractionOverride = fraction,
      length = length,
      autoResume = autoResume
    )
    call.resolve()
  }

  @PluginMethod
  fun finishListening(call: PluginCall) {
    getManager()?.finishListeningEarly()
    call.resolve()
  }

  @PluginMethod
  fun stopVoice(call: PluginCall) {
    getManager()?.cancel()
    call.resolve()
  }

  @PluginMethod
  fun speakServer(call: PluginCall) {
    val text = call.getString("text")?.trim()
    if (text.isNullOrEmpty()) {
      call.reject("text is required")
      return
    }
    val lang = call.getString("lang")?.trim()
    val mgr = getManager()
    if (mgr == null) {
      call.reject("Audio service is not ready")
      return
    }
    var settled = false
    val settleLock = Any()
    fun settle(block: () -> Unit) {
      val run = synchronized(settleLock) {
        if (settled) false
        else {
          settled = true
          true
        }
      }
      if (run) block()
    }
    mgr.speakWithServerTts(
      text = text,
      lang = lang,
      onSuccess = {
        settle {
          val ret = JSObject()
          ret.put("cancelled", false)
          call.resolve(ret)
        }
      },
      onCancelled = {
        settle {
          val ret = JSObject()
          ret.put("cancelled", true)
          call.resolve(ret)
        }
      },
      onError = { err ->
        settle { call.reject(err) }
      }
    )
  }

  @PluginMethod
  fun refreshAutoActions(call: PluginCall) {
    val act = activity as? MainActivity
    if (act != null && act.isPlayerNotificationServiceInitialized()) {
      mainHandler.post {
        act.foregroundService.refreshMediaSessionCustomActions()
      }
    }
    call.resolve()
  }

  override fun handleOnDestroy() {
    val act = activity as? MainActivity
    if (act != null && act.isPlayerNotificationServiceInitialized()) {
      act.foregroundService.voiceCompanionManager.listener = null
    }
    listenerBound = false
    super.handleOnDestroy()
  }
}
