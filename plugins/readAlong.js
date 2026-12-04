// Read-along: talks to a readaloud-worker (a separate service next to the
// Audiobookshelf server) that builds "<book>.readaloud.epub" files, and finds
// those files on library items. The worker checks the user's own
// Audiobookshelf token, so no extra login is needed.

import { CapacitorHttp } from '@capacitor/core'
import { Preferences } from '@capacitor/preferences'

export const READALONG_SUFFIX = '.readaloud.epub'
const WORKER_URL_KEY = 'readAlongWorkerUrl'

/** Whether an ebook file (server or downloaded) is a read-along epub. */
export function isReadAlongFile(file) {
  const name = file?.metadata?.filename || file?.metadata?.path || file?.filename || ''
  return name.toLowerCase().endsWith(READALONG_SUFFIX)
}

export default function ({ store, $nativeHttp }, inject) {
  let workerUrl = null
  let loaded = false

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
      if (workerUrl) await Preferences.set({ key: WORKER_URL_KEY, value: workerUrl })
      else await Preferences.remove({ key: WORKER_URL_KEY })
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

    async request(method, path, data, retried = false) {
      const base = await this.getWorkerUrl()
      if (!base) throw new Error('No read-along server set (Settings)')
      const headers = { Authorization: `Bearer ${store.getters['user/getToken']}` }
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
        return this.request(method, path, data, true)
      }
      if (res.status >= 400) {
        const body = typeof res.data === 'string' ? safeJson(res.data) : res.data
        throw new Error(body?.error || `Read-along server returned ${res.status}`)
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
