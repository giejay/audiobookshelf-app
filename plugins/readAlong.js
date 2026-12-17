// Read-along: talks to a readaloud-worker (a separate service next to the
// Audiobookshelf server) that builds "<book>.readaloud.epub" files, and finds
// those files on library items. The worker checks the user's own
// Audiobookshelf token, so no extra login is needed.

import { CapacitorHttp } from '@capacitor/core'
import { Preferences } from '@capacitor/preferences'
import { AbsVoice } from '@/plugins/capacitor'

export const READALONG_SUFFIX = '.readaloud.epub'
const WORKER_URL_KEY = 'readAlongWorkerUrl'
const VOICE_STT_KEY = 'lecternVoiceSttEnabled'
const RECAP_ENABLED_KEY = 'lecternRecapEnabled'

async function syncVoiceFlags(status) {
  try {
    if (!status) {
      await Preferences.remove({ key: VOICE_STT_KEY })
      await Preferences.remove({ key: RECAP_ENABLED_KEY })
    } else {
      await Preferences.set({ key: VOICE_STT_KEY, value: status?.voice?.stt ? 'true' : 'false' })
      await Preferences.set({ key: RECAP_ENABLED_KEY, value: status?.features?.recap ? 'true' : 'false' })
    }
    AbsVoice.refreshAutoActions().catch(() => {})
  } catch {}
}

/** Whether an ebook file (server or downloaded) is a read-along epub. */
export function isReadAlongFile(file) {
  const name = file?.metadata?.filename || file?.metadata?.path || file?.filename || ''
  return name.toLowerCase().endsWith(READALONG_SUFFIX)
}

export default function ({ store, $nativeHttp }, inject) {
  let workerUrl = null
  let loaded = false
  let aiStatusCache = null
  let aiStatusFetchedAt = 0

  const readAlong = {
    async getWorkerUrl() {
      if (!loaded) {
        const { value } = (await Preferences.get({ key: WORKER_URL_KEY })) || {}
        workerUrl = value || null
        loaded = true
      }
      return workerUrl
    },

    async setWorkerUrl(url) {
      workerUrl = (url || '').trim().replace(/\/+$/, '') || null
      loaded = true
      aiStatusCache = null
      aiStatusFetchedAt = 0
      if (workerUrl) await Preferences.set({ key: WORKER_URL_KEY, value: workerUrl })
      else {
        await Preferences.remove({ key: WORKER_URL_KEY })
        await syncVoiceFlags(null)
      }
      return workerUrl
    },

    isReadAlongFile,

    /** The read-along epub among an item's files, or null. */
    findFile(libraryItem) {
      const files = libraryItem?.libraryFiles || []
      return files.find((f) => f.fileType === 'ebook' && isReadAlongFile(f)) || null
    },

    /** Whether the item's primary ebook is its read-along (so it downloads and syncs progress). */
    isPrimary(libraryItem) {
      return isReadAlongFile(libraryItem?.media?.ebookFile)
    },

    /** Whether the worker could build a read-along for this item. */
    canBuild(libraryItem) {
      const media = libraryItem?.media
      if (!media || libraryItem.mediaType !== 'book' || libraryItem.isLocal) return false
      const hasEpub = (libraryItem.libraryFiles || []).some((f) => f.fileType === 'ebook' && f.metadata?.ext?.toLowerCase() === '.epub' && !isReadAlongFile(f))
      return hasEpub && (media.tracks?.length || media.numTracks || media.audioFiles?.length) > 0
    },

    async request(method, path, data, opts = false) {
      const retried = typeof opts === 'boolean' ? opts : Boolean(opts?.retried)
      const extraHeaders = typeof opts === 'object' && opts?.headers ? opts.headers : {}
      const base = await this.getWorkerUrl()
      if (!base) throw new Error('No read-along server set (Settings)')
      const headers = { Authorization: `Bearer ${store.getters['user/getToken']}`, ...extraHeaders }
      if (data) headers['Content-Type'] = 'application/json'

      let res
      try {
        res = await CapacitorHttp.request({ method, url: `${base}${path}`, data, headers })
      } catch (error) {
        throw new Error(`Can't reach the read-along server at ${base}`)
      }

      if (res.status === 401 && !retried) {
        // The access token may have expired. Any Audiobookshelf call refreshes
        // it through the app's usual logic; then try once more.
        await $nativeHttp.get('/api/me').catch(() => {})
        return this.request(method, path, data, { headers: extraHeaders, retried: true })
      }
      if (res.status >= 400) {
        const body = typeof res.data === 'string' ? safeJson(res.data) : res.data
        const err = new Error(body?.error || `Read-along server returned ${res.status}`)
        err.status = res.status
        throw err
      }
      return typeof res.data === 'string' ? safeJson(res.data) : res.data
    },

    health() {
      return this.request('GET', '/health')
    },
    startJob(itemId, force = false) {
      return this.request('POST', '/jobs', { itemId, force })
    },
    async latestJob(itemId) {
      const jobs = await this.request('GET', `/jobs?itemId=${encodeURIComponent(itemId)}`)
      return jobs?.[0] || null
    },
    getJob(jobId) {
      return this.request('GET', `/jobs/${encodeURIComponent(jobId)}`)
    },
    cancelJob(jobId) {
      return this.request('DELETE', `/jobs/${encodeURIComponent(jobId)}`)
    },
    async aiStatus() {
      const status = await this.request('GET', '/ai/status')
      await syncVoiceFlags(status)
      return status
    },
    /** Cached AI status (60 s TTL); returns null if no sidecar URL is configured. */
    async getAiStatus(force = false) {
      const base = await this.getWorkerUrl()
      if (!base) return null
      if (!force && aiStatusCache && Date.now() - aiStatusFetchedAt < 60_000) {
        return aiStatusCache
      }
      try {
        aiStatusCache = await this.aiStatus()
        aiStatusFetchedAt = Date.now()
        return aiStatusCache
      } catch {
        return aiStatusCache
      }
    },
    recap(itemId, { pos, length = 'short', format = 'text', prepare = 'async', lang } = {}) {
      const params = new URLSearchParams()
      if (pos) {
        if (typeof pos === 'string') {
          params.set('pos', pos)
        } else {
          if (pos.sentence) params.set('sentence', pos.sentence)
          if (pos.cfi) params.set('cfi', pos.cfi)
          if (Number.isFinite(pos.time)) params.set('time', String(pos.time))
          if (Number.isFinite(pos.fraction)) params.set('fraction', String(pos.fraction))
        }
      }
      if (length) params.set('length', length)
      if (format) params.set('format', format)
      if (prepare) params.set('prepare', prepare)
      const uiLang = lang || (typeof document !== 'undefined' && document.documentElement.lang) || (typeof navigator !== 'undefined' && navigator.language) || 'en'
      if (uiLang) params.set('lang', uiLang)
      return this.request('GET', `/items/${encodeURIComponent(itemId)}/recap?${params.toString()}`, undefined, {
        headers: { 'Accept-Language': uiLang }
      })
    },
    xray(itemId, { pos, prepare = 'async', cachedOnly = false, lang } = {}) {
      const params = new URLSearchParams()
      if (pos) {
        if (typeof pos === 'string') {
          params.set('pos', pos)
        } else {
          if (pos.sentence) params.set('sentence', pos.sentence)
          if (pos.cfi) params.set('cfi', pos.cfi)
          if (Number.isFinite(pos.time)) params.set('time', String(pos.time))
          if (Number.isFinite(pos.fraction)) params.set('fraction', String(pos.fraction))
        }
      }
      if (prepare) params.set('prepare', prepare)
      if (cachedOnly) params.set('cachedOnly', 'true')
      const uiLang = lang || (typeof document !== 'undefined' && document.documentElement.lang) || (typeof navigator !== 'undefined' && navigator.language) || 'en'
      if (uiLang) params.set('lang', uiLang)
      return this.request('GET', `/items/${encodeURIComponent(itemId)}/xray?${params.toString()}`, undefined, {
        headers: { 'Accept-Language': uiLang }
      })
    },
    recommend({ prompt = '', chips = [], limit = 6, libraryId = null, lang } = {}) {
      const uiLang = lang || (typeof document !== 'undefined' && document.documentElement.lang) || (typeof navigator !== 'undefined' && navigator.language) || 'en'
      return this.request(
        'POST',
        '/recommend',
        { prompt, chips, limit, libraryId, lang: uiLang },
        { headers: { 'Accept-Language': uiLang } }
      )
    },
    ask(itemId, { pos, selection = null, question = '', mode = 'free', format = 'text', history = [], lang } = {}) {
      const uiLang = lang || (typeof document !== 'undefined' && document.documentElement.lang) || (typeof navigator !== 'undefined' && navigator.language) || 'en'
      return this.request(
        'POST',
        `/items/${encodeURIComponent(itemId)}/ask`,
        { pos, selection, question, mode, format, history, lang: uiLang },
        { headers: { 'Accept-Language': uiLang } }
      )
    }
  }

  inject('readAlong', readAlong)
}

function safeJson(text) {
  try {
    return JSON.parse(text)
  } catch {
    return null
  }
}
