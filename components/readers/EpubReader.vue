<template>
  <div id="epub-frame" class="w-full">
    <div id="viewer" class="h-full w-full"></div>

    <div class="fixed left-0 bottom-0 h-8 w-full px-4 flex items-center" :class="isLightTheme ? 'bg-white text-black' : isDarkTheme ? 'bg-[#232323] text-white/80' : 'bg-black text-white/80'">
      <p v-if="totalLocations" class="text-xs text-slate-600">Location {{ currentLocationNum }} of {{ totalLocations }}</p>
      <div class="flex-grow" />
      <p class="text-xs">{{ progress }}%</p>
    </div>
  </div>
</template>

<script>
import ePub from 'epubjs'
import { AbsAudioPlayer } from '@/plugins/capacitor'

const READALONG_SYNC_HREF = 'readaloud/sync.json'
const READALONG_TICK_MS = 250
// a relocation this soon after a touch or page-turn call counts as the reader's own
const READALONG_USER_ACTION_MS = 2000

export default {
  props: {
    url: String,
    libraryItem: {
      type: Object,
      default: () => {}
    },
    isLocal: Boolean,
    keepProgress: Boolean,
    // highlight the sentence being read in the audiobook (read-along epub)
    readAlong: Boolean,
    // start the audio from the reading position once the book is open
    startAudio: Boolean
  },
  data() {
    return {
      readAlongItems: [],
      readAlongIndexById: null,
      readAlongCurrent: -1,
      readAlongEl: null,
      readAlongTimer: null,
      readAlongTicking: false,
      readAlongNavigating: false,
      readAlongLastUserActionAt: 0,
      // turned pages by hand: don't follow the audio until it plays again
      readAlongUserMoved: false,
      // where the audio was before paging ({ time, wasPlaying }), for readAlongReturn
      readAlongReturnTo: null,
      readAlongPaging: null,
      /** @type {ePub.Book} */
      book: null,
      /** @type {ePub.Rendition} */
      rendition: null,
      progress: 0,
      totalLocations: 0,
      currentLocationNum: 0,
      currentLocationCfi: null,
      inittingDisplay: true,
      isRefreshingUI: false,
      ereaderSettings: {
        theme: 'dark',
        font: 'serif',
        fontScale: 100,
        lineSpacing: 115,
        textStroke: 0
      }
    }
  },
  watch: {
    isPlayerOpen() {
      this.refreshUI()
    },
    '$store.state.playerIsPlaying'(playing) {
      // play after paging: the audio is already at the page, so follow it again from there
      if (playing && this.readAlong && this.readAlongUserMoved && this.readAlongSessionMatches) {
        this.readAlongUserMoved = false
        this.readAlongReturnTo = null
      }
    },
    readAlongReturnTo(back) {
      this.$emit('read-along-return', back ? back.time : null)
    }
  },
  computed: {
    /** @returns {string} */
    libraryItemId() {
      return this.libraryItem?.id
    },
    localLibraryItem() {
      if (this.isLocal) return this.libraryItem
      return this.libraryItem.localLibraryItem || null
    },
    localLibraryItemId() {
      return this.localLibraryItem?.id
    },
    serverLibraryItemId() {
      if (!this.isLocal) return this.libraryItem.id
      // Check if local library item is connected to the current server
      if (!this.libraryItem.serverAddress || !this.libraryItem.libraryItemId) return null
      if (this.$store.getters['user/getServerAddress'] === this.libraryItem.serverAddress) {
        return this.libraryItem.libraryItemId
      }
      return null
    },
    isPlayerOpen() {
      return this.$store.getters['getIsPlayerOpen']
    },
    readerHeightOffset() {
      // the audio player only shows over the page with the menu, so it takes no room
      return 104
    },
    /** @returns {Array<ePub.NavItem>} */
    chapters() {
      return this.book?.navigation?.toc || []
    },
    userItemProgress() {
      if (this.isLocal) return this.localItemProgress
      return this.serverItemProgress
    },
    localItemProgress() {
      return this.$store.getters['globals/getLocalMediaProgressById'](this.localLibraryItemId)
    },
    serverItemProgress() {
      return this.$store.getters['user/getUserMediaProgress'](this.serverLibraryItemId)
    },
    localStorageLocationsKey() {
      return `ebookLocations-${this.libraryItemId}`
    },
    savedEbookLocation() {
      if (!this.keepProgress) return null
      if (!this.userItemProgress?.ebookLocation) return null
      // Validate ebookLocation is an epubcfi
      if (!String(this.userItemProgress.ebookLocation).startsWith('epubcfi')) return null
      return this.userItemProgress.ebookLocation
    },
    isLightTheme() {
      return this.ereaderSettings.theme === 'light'
    },
    isDarkTheme() {
      return this.ereaderSettings.theme === 'dark'
    },
    themeRules() {
      const isDark = this.ereaderSettings.theme === 'dark'
      const isBlack = this.ereaderSettings.theme === 'black'
      const fontColor = isDark ? '#fff' : isBlack ? '#fff' : '#000'
      const backgroundColor = isDark ? 'rgb(35 35 35)' : isBlack ? 'rgb(0 0 0)' : 'rgb(255, 255, 255)'

      const highlight = isDark || isBlack ? 'rgba(255, 196, 0, 0.35)' : 'rgba(255, 196, 0, 0.45)'

      return {
        '*': {
          color: `${fontColor}!important`,
          'background-color': `${backgroundColor}!important`,
          'line-height': this.ereaderSettings.lineSpacing + '%!important',
          '-webkit-text-stroke': this.ereaderSettings.textStroke / 100 + 'px ' + fontColor + '!important'
        },
        a: {
          color: `${fontColor}!important`
        },
        // a long press plays from a sentence, so it must not start a text selection
        ...(this.readAlong ? { body: { '-webkit-user-select': 'none!important', 'user-select': 'none!important', '-webkit-touch-callout': 'none!important' } } : {}),
        // more specific than "*", so it wins over the theme background
        '.readalong-active': {
          'background-color': `${highlight}!important`,
          'border-radius': '3px'
        }
      }
    },
    /** The playback session is for this book (streamed or downloaded). */
    readAlongSessionMatches() {
      const session = this.$store.state.currentPlaybackSession
      if (!session) return false
      const ids = [this.serverLibraryItemId, this.libraryItem?.id, this.localLibraryItemId].filter(Boolean)
      return ids.includes(session.libraryItemId) || ids.includes(session.localLibraryItem?.id) || ids.includes(session.localLibraryItem?.libraryItemId)
    }
  },
  methods: {
    updateSettings(settings) {
      this.ereaderSettings = settings

      if (!this.rendition) return

      this.applyTheme()

      const fontScale = settings.fontScale || 100
      this.rendition.themes.fontSize(`${fontScale}%`)
      this.rendition.themes.font(settings.font)
      this.rendition.spread(settings.spread || 'auto')
    },
    goToChapter(href) {
      this.readAlongNoteUserAction(true)
      return this.rendition?.display(href)
    },
    async prev() {
      if (this.rendition) {
        this.readAlongNoteUserAction(true)
        await this.afterSnap()
        this.rendition.prev()
      }
    },
    async next() {
      if (this.rendition) {
        this.readAlongNoteUserAction(true)
        await this.afterSnap()
        this.rendition.next()
      }
    },
    /**
     * At the end of every touch epubjs animates the page back into place (80 ms).
     * A page turn from a tap must wait for that, or the animation undoes it.
     */
    async afterSnap() {
      const snapper = this.rendition?.manager?.snapper
      if (!snapper) return
      await new Promise((resolve) => setTimeout(resolve, 0))
      for (let i = 0; snapper.snapping && i < 25; i++) {
        await new Promise((resolve) => setTimeout(resolve, 20))
      }
    },
    /**
     * @param {object} payload
     * @param {string} payload.ebookLocation - CFI of the current location
     * @param {string} payload.ebookProgress - eBook Progress Percentage
     */
    async updateProgress(payload) {
      if (!this.keepProgress) return
      // remember when the reading position was saved, to tell later whether the
      // audio has moved on since (see readAlongInitialAudioTime)
      if (this.readAlong) localStorage.setItem(this.readAlongSavedAtKey(), String(Date.now()))

      // Update local item
      if (this.localLibraryItemId) {
        const localPayload = {
          localLibraryItemId: this.localLibraryItemId,
          ...payload
        }
        const localResponse = await this.$db.updateLocalEbookProgress(localPayload)
        if (localResponse.localMediaProgress) {
          this.$store.commit('globals/updateLocalMediaProgress', localResponse.localMediaProgress)
        }
      }

      // Update server item
      if (this.serverLibraryItemId) {
        this.$nativeHttp.patch(`/api/me/progress/${this.serverLibraryItemId}`, payload).catch((error) => {
          console.error('EpubReader.updateProgress failed:', error)
        })
      }
    },
    getAllEbookLocationData() {
      const locations = []
      let totalSize = 0 // Total in bytes

      for (const key in localStorage) {
        if (!localStorage.hasOwnProperty(key) || !key.startsWith('ebookLocations-')) {
          continue
        }

        try {
          const ebookLocations = JSON.parse(localStorage[key])
          if (!ebookLocations.locations) throw new Error('Invalid locations object')

          ebookLocations.key = key
          ebookLocations.size = (localStorage[key].length + key.length) * 2
          locations.push(ebookLocations)
          totalSize += ebookLocations.size
        } catch (error) {
          console.error('Failed to parse ebook locations', key, error)
          localStorage.removeItem(key)
        }
      }

      // Sort by oldest lastAccessed first
      locations.sort((a, b) => a.lastAccessed - b.lastAccessed)

      return {
        locations,
        totalSize
      }
    },
    /** @param {string} locationString */
    checkSaveLocations(locationString) {
      const maxSizeInBytes = 3000000 // Allow epub locations to take up to 3MB of space
      const newLocationsSize = JSON.stringify({ lastAccessed: Date.now(), locations: locationString }).length * 2

      // Too large overall
      if (newLocationsSize > maxSizeInBytes) {
        console.error('Epub locations are too large to store. Size =', newLocationsSize)
        return
      }

      const ebookLocationsData = this.getAllEbookLocationData()

      let availableSpace = maxSizeInBytes - ebookLocationsData.totalSize

      // Remove epub locations until there is room for locations
      while (availableSpace < newLocationsSize && ebookLocationsData.locations.length) {
        const oldestLocation = ebookLocationsData.locations.shift()
        console.log(`Removing cached locations for epub "${oldestLocation.key}" taking up ${oldestLocation.size} bytes`)
        availableSpace += oldestLocation.size
        localStorage.removeItem(oldestLocation.key)
      }

      console.log(`Cacheing epub locations with key "${this.localStorageLocationsKey}" taking up ${newLocationsSize} bytes`)
      this.saveLocations(locationString)
    },
    /** @param {string} locationString */
    saveLocations(locationString) {
      localStorage.setItem(
        this.localStorageLocationsKey,
        JSON.stringify({
          lastAccessed: Date.now(),
          locations: locationString
        })
      )
    },
    loadLocations() {
      const locationsObjString = localStorage.getItem(this.localStorageLocationsKey)
      if (!locationsObjString) return null

      const locationsObject = JSON.parse(locationsObjString)

      // Remove invalid location objects
      if (!locationsObject.locations) {
        console.error('Invalid epub locations stored', this.localStorageLocationsKey)
        localStorage.removeItem(this.localStorageLocationsKey)
        return null
      }

      // Update lastAccessed
      this.saveLocations(locationsObject.locations)

      return locationsObject.locations
    },
    /** @param {string} location - CFI of the new location */
    relocated(location) {
      console.log(`[EpubReader] relocated ${location.start.cfi}`)
      // the reader turned the page themselves (a swipe, tap, volume key or the
      // table of contents), not a resize or our own following: the audio
      // pauses and moves along with the pages
      if (this.readAlong && !this.readAlongNavigating && !this.inittingDisplay && Date.now() - this.readAlongLastUserActionAt < READALONG_USER_ACTION_MS) {
        this.readAlongOnUserPaged()
      }
      if (this.inittingDisplay) {
        console.log(`[EpubReader] relocated but initting display ${location.start.cfi}`)
        return
      }
      this.currentLocationNum = location.start.location

      if (this.currentLocationCfi === location.start.cfi) {
        console.log(`[EpubReader] location already saved`, location.start.cfi)
        return
      }

      console.log(`[EpubReader] Saving new location ${location.start.cfi}`)
      this.currentLocationCfi = location.start.cfi

      if (location.end.percentage) {
        this.updateProgress({
          ebookLocation: location.start.cfi,
          ebookProgress: location.end.percentage
        })
        this.progress = Math.round(location.end.percentage * 100)
      } else {
        this.updateProgress({
          ebookLocation: location.start.cfi
        })
      }
    },
    initEpub() {
      this.progress = Math.round((this.userItemProgress?.ebookProgress || 0) * 100)

      /** @type {EpubReader} */
      const reader = this

      // Use axios to make request because we have token refresh logic in interceptor
      const customRequest = async (url) => {
        try {
          return this.$axios.$get(url, {
            responseType: 'arraybuffer'
          })
        } catch (error) {
          console.error('EpubReader.initEpub customRequest failed:', error)
          throw error
        }
      }

      console.log('[EpubReader] initEpub', reader.url)
      /** @type {ePub.Book} */
      reader.book = new ePub(reader.url, {
        width: window.innerWidth,
        height: window.innerHeight - this.readerHeightOffset,
        openAs: 'epub',
        requestMethod: this.isLocal ? null : customRequest
      })

      /** @type {ePub.Rendition} */
      reader.rendition = reader.book.renderTo('viewer', {
        width: window.innerWidth,
        height: window.innerHeight - this.readerHeightOffset,
        snap: true,
        manager: 'continuous',
        flow: 'paginated'
      })

      reader.book.ready.then(async () => {
        console.log('%c [EpubReader] Book ready', 'color:cyan;')

        let displayCfi = reader.book.locations.start
        if (this.savedEbookLocation && reader.book.spine.get(this.savedEbookLocation)) {
          displayCfi = this.savedEbookLocation
        }

        // read-along: open where the audio is, if it moved on since the last read here
        let readAlongStartIndex = -1
        if (this.readAlong && (await this.loadReadAlongSync())) {
          const audioTime = await this.readAlongInitialAudioTime()
          if (audioTime !== null) {
            readAlongStartIndex = Math.max(0, this.readAlongIndexAt(audioTime))
            displayCfi = this.readAlongItems[readAlongStartIndex].href
          }
        }

        reader.rendition.on('displayed', async () => {
          console.log('%c [EpubReader] Rendition displayed', 'color:blue;')

          // Overriding the needsSnap function in epubjs `snap.js` to fix a bug with scrollLeft being a decimal
          reader.rendition.manager.snapper.needsSnap = function () {
            let left = Math.round(this.scrollLeft)
            let snapWidth = this.layout.pageWidth * this.layout.divisor
            return left % snapWidth !== 0
          }
        })

        reader.rendition.on('rendered', (section, view) => {
          this.applyTheme()
          // a (re)rendered chapter has lost its highlight; show it again on the next tick
          if (this.readAlong) this.readAlongCurrent = -1
          console.log('%c [EpubReader] Rendition rendered', 'color:red;', section, view)
        })

        // set up event listeners
        reader.rendition.on('relocated', reader.relocated)

        reader.rendition.on('displayError', (err) => {
          console.log('[EpubReader] Display error', err)
        })

        reader.rendition.on('touchstart', (event) => {
          this.readAlongNoteUserAction()
          this.$emit('touchstart', event)
        })
        reader.rendition.on('touchend', (event) => {
          this.$emit('touchend', event)
        })

        // load ebook cfi locations
        const savedLocations = this.loadLocations()
        if (savedLocations) {
          reader.book.locations.load(savedLocations)
          this.totalLocations = reader.book.locations.length()
        } else {
          reader.book.locations.generate(100).then(() => {
            this.totalLocations = reader.book.locations.length()
            this.currentLocationNum = reader.rendition.currentLocation()?.start.location || 0
            this.checkSaveLocations(reader.book.locations.save())
          })
        }

        // TODO: To get the correct page need to render twice. On book ready and after first display. Figure out why
        console.log(`[EpubReader] Displaying cfi ${displayCfi}`)
        this.currentLocationCfi = displayCfi
        await reader.rendition.display(displayCfi)
        await reader.rendition.display(displayCfi)
        this.inittingDisplay = false

        if (this.readAlongItems.length) {
          if (readAlongStartIndex >= 0) await this.readAlongShow(readAlongStartIndex)
          this.initReadAlong()
          if (this.startAudio) this.readAlongListenFromHere()
        }
      })
    },
    //
    // Read-along: highlight the sentence the audiobook is reading
    //
    async loadReadAlongSync() {
      try {
        let sync = await this.book.load(READALONG_SYNC_HREF)
        if (typeof sync === 'string') sync = JSON.parse(sync)
        const items = (sync?.items || []).slice().sort((a, b) => a.start - b.start)
        this.readAlongItems = Object.freeze(items)
        this.readAlongIndexById = new Map(items.map((item, i) => [`${item.href}#${item.id}`, i]))
        console.log(`[EpubReader] read-along with ${items.length} sentences`)
        return items.length > 0
      } catch (error) {
        console.error('[EpubReader] failed to load read-along sync map', error)
        this.$toast.error('This read-along file has no sync data')
        return false
      }
    },
    readAlongSavedAtKey() {
      return `readAlongEbookSavedAt-${this.serverLibraryItemId || this.localLibraryItemId || this.libraryItemId}`
    },
    /**
     * Where to open the book on the audio timeline, or null to open at the saved
     * reading position: the player's position when this book is playing, else
     * the saved listening position if it was saved after the last reading here.
     */
    async readAlongInitialAudioTime() {
      if (this.readAlongSessionMatches) {
        const { value } = await AbsAudioPlayer.getCurrentTime().catch(() => ({}))
        if (Number(value) > 0) return Number(value)
      }
      const progress = this.userItemProgress
      const audioTime = Number(progress?.currentTime) || 0
      if (!audioTime) return null
      if (!this.savedEbookLocation) return audioTime
      const ebookSavedAt = Number(localStorage.getItem(this.readAlongSavedAtKey())) || 0
      // the server bumps lastUpdate for reading too, so allow a little slack
      return Number(progress.lastUpdate) > ebookSavedAt + 10000 ? audioTime : null
    },
    /** The first sentence on the page being read, or -1. */
    readAlongFirstVisibleIndex() {
      const location = this.rendition.currentLocation()
      const startCfi = location?.start?.cfi
      const href = location?.start?.href
      const contents = href && this.readAlongContentsFor(href)
      if (!startCfi || !contents) return -1
      const compare = new ePub.CFI()
      for (let i = 0; i < this.readAlongItems.length; i++) {
        const item = this.readAlongItems[i]
        if (item.href !== href) continue
        const el = contents.document.getElementById(item.id)
        if (!el) continue
        const elCfi = contents.cfiFromNode(el)
        if (compare.compare(elCfi, startCfi) >= 0) return i
        // the page starts right at the beginning of this sentence's text (".../1:0)")
        if (startCfi.startsWith(elCfi.slice(0, -1) + '/') && /\/1:0\)$/.test(startCfi)) return i
      }
      return -1
    },
    /** For pages without narrated text (a chapter title): the first sentence of a later chapter, or -1. */
    readAlongFirstIndexAfterPage() {
      const sectionIndex = this.rendition.currentLocation()?.start?.index
      if (sectionIndex === undefined) return -1
      return this.readAlongItems.findIndex((item) => (this.book.spine.get(item.href)?.index ?? -1) > sectionIndex)
    },
    /**
     * Listen from the page being read. While this book is already playing and
     * the reader is following it, the audio is left where it is; otherwise it
     * plays from the first sentence on the page.
     */
    async readAlongListenFromHere() {
      if (this.readAlongSessionMatches && !this.readAlongUserMoved && this.readAlongCurrent >= 0) {
        if (!this.$store.state.playerIsPlaying) AbsAudioPlayer.playPlayer()
        return
      }
      let index = this.readAlongFirstVisibleIndex()
      if (index < 0) index = this.readAlongFirstIndexAfterPage()
      if (index < 0) index = this.readAlongCurrent
      if (!this.readAlongItems[index]) {
        this.$toast.info('No narrated text on this page')
        return
      }
      await this.readAlongPlayFrom(index)
    },
    /** Plays the audio from a sentence and follows it again. */
    async readAlongPlayFrom(index) {
      const item = this.readAlongItems[index]
      this.readAlongUserMoved = false
      this.readAlongReturnTo = null
      if (this.readAlongSessionMatches) {
        await AbsAudioPlayer.seek({ value: item.start })
        if (!this.$store.state.playerIsPlaying) AbsAudioPlayer.playPlayer()
      } else {
        const libraryItemId = this.isLocal ? this.libraryItem.id : this.libraryItem.localLibraryItem?.id || this.libraryItem.id
        this.$store.commit('setPlayerIsStartingPlayback', libraryItemId)
        this.$eventBus.$emit('play-item', { libraryItemId, serverLibraryItemId: this.serverLibraryItemId, startTime: item.start })
      }
      await this.readAlongShow(index)
    },
    /**
     * The reader turned a page by hand. While this book's audio is loaded, the
     * audio pauses and moves to the first sentence of the new page, so play
     * continues from what is on screen. The position from before the first
     * turn is kept for readAlongReturn. Turns are handled one after another.
     */
    readAlongOnUserPaged() {
      this.readAlongUserMoved = true
      this.readAlongPaging = (this.readAlongPaging || Promise.resolve()).then(async () => {
        if (!this.readAlongSessionMatches || !this.readAlongItems.length) return
        try {
          if (!this.readAlongReturnTo) {
            const { value } = await AbsAudioPlayer.getCurrentTime()
            this.readAlongReturnTo = { time: Number(value) || 0, wasPlaying: this.$store.state.playerIsPlaying }
          }
          if (this.$store.state.playerIsPlaying) await AbsAudioPlayer.pausePlayer()
          let index = this.readAlongFirstVisibleIndex()
          if (index < 0) index = this.readAlongFirstIndexAfterPage()
          if (index < 0) return
          await AbsAudioPlayer.seek({ value: this.readAlongItems[index].start })
          await this.readAlongShow(index)
        } catch (error) {
          console.error('[EpubReader] moving the audio along with the page failed', error)
        }
      })
    },
    /** Undoes the paging: back to where the audio was before the first page turn. */
    async readAlongReturn() {
      const back = this.readAlongReturnTo
      if (!back) return
      this.readAlongReturnTo = null
      this.readAlongUserMoved = false
      await AbsAudioPlayer.seek({ value: back.time })
      await this.readAlongShow(this.readAlongIndexAt(back.time))
      if (back.wasPlaying) AbsAudioPlayer.playPlayer()
    },
    /** A long press on the page (from Reader): play from the sentence under the finger. */
    readAlongPlayFromTarget(target) {
      const contents = this.rendition?.getContents().find((c) => c.document === target?.ownerDocument)
      if (contents) this.readAlongSeekToElement(contents, target)
    },
    initReadAlong() {
      // double-click a sentence to play from there (on touch screens: long press, via readAlongPlayFromTarget)
      this.rendition.hooks.content.register((contents) => {
        contents.document.addEventListener('dblclick', (event) => this.readAlongSeekToElement(contents, event.target))
      })

      clearInterval(this.readAlongTimer)
      this.readAlongTimer = setInterval(this.readAlongTick, READALONG_TICK_MS)
    },
    /** Index of the last sentence that starts at or before `time`. */
    readAlongIndexAt(time) {
      const items = this.readAlongItems
      let lo = 0
      let hi = items.length - 1
      let found = -1
      while (lo <= hi) {
        const mid = (lo + hi) >> 1
        if (items[mid].start <= time) {
          found = mid
          lo = mid + 1
        } else {
          hi = mid - 1
        }
      }
      return found
    },
    async readAlongTick() {
      if (this.readAlongTicking || this.inittingDisplay || !this.readAlongItems.length || !this.readAlongSessionMatches) return
      this.readAlongTicking = true
      try {
        const { value } = await AbsAudioPlayer.getCurrentTime()
        const index = this.readAlongIndexAt(Number(value) || 0)
        if (index !== this.readAlongCurrent) await this.readAlongShow(index)
      } catch (error) {
        console.error('[EpubReader] read-along tick failed', error)
      } finally {
        this.readAlongTicking = false
      }
    },
    readAlongContentsFor(href) {
      return this.rendition.getContents().find((c) => this.book.spine.get(c.sectionIndex)?.href === href) || null
    },
    async readAlongShow(index) {
      this.readAlongEl?.classList.remove('readalong-active')
      this.readAlongEl = null
      this.readAlongCurrent = index
      const item = this.readAlongItems[index]
      if (!item) return

      const following = !this.readAlongUserMoved
      let contents = this.readAlongContentsFor(item.href)
      if (!contents && following) {
        // the sentence is in a chapter that isn't rendered: go there
        await this.readAlongDisplay(`${item.href}#${item.id}`)
        contents = this.readAlongContentsFor(item.href)
      }
      const el = contents?.document.getElementById(item.id)
      if (!el) return
      el.classList.add('readalong-active')
      this.readAlongEl = el

      if (following && !this.readAlongIsVisible(contents, el)) {
        await this.readAlongDisplay(contents.cfiFromNode(el))
      }
    },
    readAlongIsVisible(contents, el) {
      const location = this.rendition.currentLocation()
      if (!location?.start?.cfi || !location?.end?.cfi) return false
      const cfi = contents.cfiFromNode(el)
      const compare = new ePub.CFI()
      return compare.compare(cfi, location.start.cfi) >= 0 && compare.compare(cfi, location.end.cfi) <= 0
    },
    async readAlongDisplay(target) {
      this.readAlongNavigating = true
      try {
        await this.rendition.display(target)
      } finally {
        // relocated fires right after display; let it pass before listening again
        setTimeout(() => (this.readAlongNavigating = false), 300)
      }
    },
    readAlongSeekToElement(contents, target) {
      if (!this.readAlongItems.length) return
      const href = this.book.spine.get(contents.sectionIndex)?.href
      for (let el = target; el && el.nodeType === 1; el = el.parentElement) {
        const index = el.id ? this.readAlongIndexById?.get(`${href}#${el.id}`) : undefined
        if (index !== undefined) {
          this.readAlongPlayFrom(index)
          return
        }
      }
    },
    /**
     * Remembers that the next relocation comes from the reader's own hand. A
     * page turn or chapter jump also stops following right away: otherwise the
     * tick can pull the reader back to the audio before epubjs reports the new
     * location, and two displays at once leave epubjs stuck.
     */
    readAlongNoteUserAction(navigating = false) {
      this.readAlongLastUserActionAt = Date.now()
      if (navigating && this.readAlong) this.readAlongUserMoved = true
    },
    applyTheme() {
      if (!this.rendition) return
      this.rendition.getContents().forEach((c) => {
        c.addStylesheetRules(this.themeRules)
      })
    },
    async screenOrientationChange() {
      if (this.isRefreshingUI) return
      this.isRefreshingUI = true
      const windowWidth = window.innerWidth
      this.refreshUI()

      // Window width does not always change right away. Wait up to 250ms for a change.
      // iPhone 10 on iOS 16 took between 100 - 200ms to update when going from portrait to landscape
      //   but landscape to portrait was immediate
      for (let i = 0; i < 5; i++) {
        await new Promise((resolve) => setTimeout(resolve, 50))
        if (window.innerWidth !== windowWidth) {
          this.refreshUI()
          break
        }
      }

      this.isRefreshingUI = false
    },
    refreshUI() {
      if (this.rendition?.resize) {
        this.rendition.resize(window.innerWidth, window.innerHeight - this.readerHeightOffset)
      }
    }
  },
  mounted() {
    this.initEpub()

    if (screen.orientation) {
      // Not available on ios
      screen.orientation.addEventListener('change', this.screenOrientationChange)
    } else {
      document.addEventListener('orientationchange', this.screenOrientationChange)
    }
    window.addEventListener('resize', this.screenOrientationChange)
  },
  beforeDestroy() {
    clearInterval(this.readAlongTimer)
    this.book?.destroy()

    if (screen.orientation) {
      // Not available on ios
      screen.orientation.removeEventListener('change', this.screenOrientationChange)
    } else {
      document.removeEventListener('orientationchange', this.screenOrientationChange)
    }
    window.removeEventListener('resize', this.screenOrientationChange)
  }
}
</script>

<style>
#epub-frame {
  height: calc(100% - 32px);
  max-height: calc(100% - 32px);
  overflow: hidden;
}
.reader-player-open #epub-frame {
  height: calc(100% - 132px);
  max-height: calc(100% - 132px);
  overflow: hidden;
}
</style>
