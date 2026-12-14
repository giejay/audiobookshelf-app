import { registerPlugin, WebPlugin } from '@capacitor/core'

class AbsTtsWeb extends WebPlugin {
  async speak({ text, lang }) {
    if (!text || typeof window === 'undefined' || !window.speechSynthesis) {
      throw new Error('Device text-to-speech is not available')
    }
    window.speechSynthesis.cancel()
    const utterance = new SpeechSynthesisUtterance(text)
    if (lang) utterance.lang = lang
    utterance.onstart = () => this.notifyListeners('onTtsState', { speaking: true })
    utterance.onend = () => this.notifyListeners('onTtsState', { speaking: false })
    utterance.onerror = () => this.notifyListeners('onTtsState', { speaking: false })
    window.speechSynthesis.speak(utterance)
  }

  async stop() {
    if (typeof window !== 'undefined' && window.speechSynthesis) {
      window.speechSynthesis.cancel()
    }
    this.notifyListeners('onTtsState', { speaking: false })
  }
}

const AbsTts = registerPlugin('AbsTts', {
  web: () => new AbsTtsWeb()
})

export { AbsTts }
