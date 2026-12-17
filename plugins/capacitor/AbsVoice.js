import { registerPlugin, WebPlugin } from '@capacitor/core'

class AbsVoiceWeb extends WebPlugin {
  async checkMicPermission() {
    return { granted: false }
  }

  async requestMicPermission() {
    return { granted: false }
  }

  async getState() {
    return { state: 'idle', micGranted: false }
  }

  async startVoiceAsk() {
    throw new Error('Voice Ask is only available on the native Android app')
  }

  async startVoiceRecap() {
    throw new Error('Voice Recap is only available on the native Android app')
  }

  async finishListening() {}

  async stopVoice() {}

  async speakServer() {
    throw new Error('Server TTS playback requires the native Android app')
  }

  async refreshAutoActions() {}
}

const AbsVoice = registerPlugin('AbsVoice', {
  web: () => new AbsVoiceWeb()
})

export { AbsVoice }
