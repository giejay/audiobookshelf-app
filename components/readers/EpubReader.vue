<template>
  <div id="epub-frame" class="w-full relative">
    <div id="viewer" class="h-full w-full"></div>

    <!-- Active long-press selection overlay & draggable handles -->
    <div v-if="selectionState" class="fixed inset-0 pointer-events-none z-40">
      <div
        v-for="(rect, idx) in selectionState.rects"
        :key="idx"
        class="fixed rounded-sm"
        :style="{
          left: rect.left + 'px',
          top: rect.top + 'px',
          width: rect.width + 'px',
          height: rect.height + 'px',
          backgroundColor: isLightTheme ? 'rgba(59, 130, 246, 0.28)' : 'rgba(250, 204, 21, 0.30)'
        }"
      />

      <!-- Draggable start handle (left edge of first selected rect) -->
      <div
        v-if="selectionStartHandle"
        class="fixed pointer-events-auto touch-none"
        :style="selectionStartHandle.hitStyle"
        @touchstart.stop.prevent="startHandleDrag('start', $event)"
        @mousedown.stop.prevent="startHandleDrag('start', $event)"
        @click.stop
      >
        <div
          class="absolute"
          :style="selectionStartHandle.barStyle"
          :class="isLightTheme ? 'bg-blue-500' : 'bg-amber-400'"
        />
        <div
          class="absolute shadow-md"
          :style="selectionStartHandle.knobStyle"
          :class="isLightTheme ? 'bg-blue-500' : 'bg-amber-400'"
        />
      </div>

      <!-- Draggable end handle (right edge of last selected rect) -->
      <div
        v-if="selectionEndHandle"
        class="fixed pointer-events-auto touch-none"
        :style="selectionEndHandle.hitStyle"
        @touchstart.stop.prevent="startHandleDrag('end', $event)"
        @mousedown.stop.prevent="startHandleDrag('end', $event)"
        @click.stop
      >
        <div
          class="absolute"
          :style="selectionEndHandle.barStyle"
          :class="isLightTheme ? 'bg-blue-500' : 'bg-amber-400'"
        />
        <div
          class="absolute shadow-md"
          :style="selectionEndHandle.knobStyle"
          :class="isLightTheme ? 'bg-blue-500' : 'bg-amber-400'"
        />
      </div>
    </div>

    <!-- Floating long-press action popup (hidden while actively dragging a handle) -->
    <div
      v-if="selectionState && !draggingHandle"
      class="fixed z-50 flex flex-col rounded-xl shadow-xl border overflow-hidden select-none"
      :class="isLightTheme ? 'bg-white text-black border-gray-300' : 'bg-[#2c2c2c] text-white border-white/15'"
      :style="selectionPopupStyle"
      @touchstart.stop
      @touchend.stop
      @mousedown.stop
      @mouseup.stop
      @click.stop
    >
      <div class="flex items-center overflow-x-auto">
        <button
          v-if="readAlong && selectionState.sentenceIndex >= 0"
          type="button"
          class="flex items-center gap-1 px-3 py-2 text-xs font-semibold whitespace-nowrap"
          :class="isLightTheme ? 'bg-amber-100 text-amber-900 active:bg-amber-200' : 'bg-amber-500/25 text-amber-300 active:bg-amber-500/40'"
          @click="selectionPlayFromHere"
        >
          <span class="material-symbols text-base leading-none">play_arrow</span>
          <span>Play from here</span>
        </button>

        <button
          v-if="selectionState.xrayEntity"
          type="button"
          class="flex items-center gap-1 px-2.5 py-2 text-xs font-medium whitespace-nowrap border-l"
          :class="isLightTheme ? 'border-gray-200 text-amber-800 active:bg-gray-100' : 'border-white/10 text-amber-300 active:bg-white/10'"
          @click="selectionOpenXray"
        >
          <span>X-Ray</span>
        </button>

        <!-- AI actions when Ask is enabled on the sidecar -->
        <template v-if="aiAskEnabled">
          <button
            type="button"
            class="flex items-center gap-1 px-2.5 py-2 text-xs whitespace-nowrap border-l"
            :class="isLightTheme ? 'border-gray-200 active:bg-gray-100' : 'border-white/10 active:bg-white/10'"
            @click="selectionAskAction('translate', true)"
          >
            <span>Translate</span>
          </button>

          <button
            type="button"
            class="flex items-center gap-1 px-2.5 py-2 text-xs whitespace-nowrap border-l"
            :class="isLightTheme ? 'border-gray-200 active:bg-gray-100' : 'border-white/10 active:bg-white/10'"
            @click="selectionAskAction(selectionIsSingleWord ? 'define' : 'explain', true)"
          >
            <span>{{ selectionIsSingleWord ? 'Define' : 'Explain' }}</span>
          </button>

          <button
            type="button"
            class="flex items-center gap-1 px-2.5 py-2 text-xs whitespace-nowrap border-l"
            :class="isLightTheme ? 'border-gray-200 active:bg-gray-100' : 'border-white/10 active:bg-white/10'"
            @click="selectionAskAction('free', false)"
          >
            <span>Ask</span>
          </button>

          <button
            type="button"
            class="flex items-center gap-0.5 px-2.5 py-2 text-xs whitespace-nowrap border-l"
            :class="isLightTheme ? 'border-gray-200 active:bg-gray-100' : 'border-white/10 active:bg-white/10'"
            @click="selectionMoreOpen = !selectionMoreOpen"
          >
            <span>More</span>
          </button>
        </template>

        <!-- Non-AI popup (no provider / AI off): Play from here, Sentence, Copy, Highlight -->
        <template v-else>
          <button
            v-if="selectionState.canExpandSentence"
            type="button"
            class="flex items-center gap-1 px-2.5 py-2 text-xs whitespace-nowrap border-l"
            :class="isLightTheme ? 'border-gray-200 active:bg-gray-100' : 'border-white/10 active:bg-white/10'"
            @click="selectionExpandToSentence"
          >
            <span>Sentence</span>
          </button>

          <button
            type="button"
            class="flex items-center gap-1 px-3 py-2 text-xs whitespace-nowrap border-l"
            :class="isLightTheme ? 'border-gray-200 active:bg-gray-100' : 'border-white/10 active:bg-white/10'"
            @click="selectionCopy"
          >
            <span class="material-symbols text-base leading-none">content_copy</span>
            <span>Copy</span>
          </button>

          <button
            v-if="selectionState.cfiRange"
            type="button"
            class="flex items-center gap-1 px-3 py-2 text-xs whitespace-nowrap border-l"
            :class="isLightTheme ? 'border-gray-200 active:bg-gray-100' : 'border-white/10 active:bg-white/10'"
            @click="selectionToggleHighlight"
          >
            <span class="material-symbols text-base leading-none">{{ selectionState.highlightId ? 'ink_eraser' : 'border_color' }}</span>
            <span>{{ selectionState.highlightId ? 'Remove' : 'Highlight' }}</span>
          </button>
        </template>
      </div>

      <!-- Secondary "More" row when AI is on -->
      <div
        v-if="aiAskEnabled && selectionMoreOpen"
        class="flex items-center justify-end border-t"
        :class="isLightTheme ? 'border-gray-200 bg-gray-50' : 'border-white/10 bg-black/20'"
      >
        <button
          v-if="selectionState.canExpandSentence"
          type="button"
          class="flex items-center gap-1 px-3 py-2 text-xs whitespace-nowrap"
          :class="isLightTheme ? 'active:bg-gray-200' : 'active:bg-white/10'"
          @click="selectionExpandToSentence"
        >
          <span>Sentence</span>
        </button>

        <button
          type="button"
          class="flex items-center gap-1 px-3 py-2 text-xs whitespace-nowrap border-l"
          :class="isLightTheme ? 'border-gray-200 active:bg-gray-200' : 'border-white/10 active:bg-white/10'"
          @click="selectionCopy"
        >
          <span class="material-symbols text-base leading-none">content_copy</span>
          <span>Copy</span>
        </button>

        <button
          v-if="selectionState.cfiRange"
          type="button"
          class="flex items-center gap-1 px-3 py-2 text-xs whitespace-nowrap border-l"
          :class="isLightTheme ? 'border-gray-200 active:bg-gray-200' : 'border-white/10 active:bg-white/10'"
          @click="selectionToggleHighlight"
        >
          <span class="material-symbols text-base leading-none">{{ selectionState.highlightId ? 'ink_eraser' : 'border_color' }}</span>
          <span>{{ selectionState.highlightId ? 'Remove' : 'Highlight' }}</span>
        </button>
      </div>
    </div>

    <!-- read-alongs show the audio time here instead (ReadAlongBar) -->
    <div v-if="!readAlongItems.length" class="fixed left-0 bottom-0 h-8 w-full px-4 flex items-center" :class="isLightTheme ? 'bg-white text-black' : isDarkTheme ? 'bg-[#232323] text-white/80' : 'bg-black text-white/80'">
      <p v-if="totalLocations" class="text-xs text-slate-600">Location {{ currentLocationNum }} of {{ totalLocations }}</p>
      <div class="flex-grow" />
      <p class="text-xs">{{ progress }}%</p>
    </div>
  </div>
</template>

<script>
import ePub from 'epubjs'
import { AbsAudioPlayer } from '@/plugins/capacitor'
import { patchSnapper } from '@/utils/readerGestures'

const READALONG_SYNC_HREF = 'readaloud/sync.json'
const READALONG_TICK_MS = 250
// a relocation this soon after a touch or page-turn call counts as the reader's own
const READALONG_USER_ACTION_MS = 2000
// a relocation this soon after a resize comes from laying out the pages again
const RESIZE_SETTLE_MS = 1000
// time for the status bar to disappear after the menu closes
const MENU_CLOSED_MS = 1000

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
    // the menu is open
    showingToolbar: Boolean,
    // start the audio from the reading position once the book is open
    startAudio: Boolean,
    // known X-Ray entries up to the reader's position (for long-press X-Ray button)
    xrayEntries: {
      type: Array,
      default: () => []
    },
    // whether Ask AI actions are active on the sidecar
    aiAskEnabled: Boolean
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
      // active long-press selection state & persisted per-book highlights
      selectionState: null,
      selectionMoreOpen: false,
      draggingHandle: null,
      dragAnchor: null,
      highlights: [],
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
    showingToolbar(showing) {
      clearTimeout(this.menuClosedTimer)
      // once the status bar is gone again, catch up with a height that did change
      if (!showing) this.menuClosedTimer = setTimeout(() => this.refreshUI(), MENU_CLOSED_MS)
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
        // Text inside a line stays see-through: with a background of its own, every sentence
        // of a read-along would cover the tails (g, p, y) of the line above it
        'span, a, em, i, b, strong, small, cite, q, u, s, sub, sup, code, abbr': {
          'background-color': 'transparent!important'
        },
        a: {
          color: `${fontColor}!important`
        },
        // suppress the native WebView text-selection callout so our custom long-press popup owns selection
        body: {
          '-webkit-user-select': 'none!important',
          'user-select': 'none!important',
          '-webkit-touch-callout': 'none!important'
        },
        // more specific than "*", so it wins over the theme background
        '.readalong-active': {
          'background-color': `${highlight}!important`,
          'border-radius': '3px'
        }
      }
    },
    highlightsStorageKey() {
      return `ebookHighlights-${this.serverLibraryItemId || this.localLibraryItemId || this.libraryItemId}`
    },
    selectionIsSingleWord() {
      const t = (this.selectionState?.text || '').trim()
      return Boolean(t && !/\s/.test(t))
    },
    selectionStartHandle() {
      const first = this.selectionState?.rects?.[0]
      if (!first) return null
      const hitW = 40
      const hitH = first.height + 28
      const x = first.left
      const y = first.top
      return {
        hitStyle: {
          left: `${Math.round(x - hitW + 10)}px`,
          top: `${Math.round(y)}px`,
          width: `${hitW}px`,
          height: `${Math.round(hitH)}px`
        },
        barStyle: {
          left: `${hitW - 11}px`,
          top: '0px',
          width: '2px',
          height: `${Math.round(first.height)}px`
        },
        knobStyle: {
          left: `${hitW - 24}px`,
          top: `${Math.round(first.height - 2)}px`,
          width: '15px',
          height: '15px',
          borderRadius: '50% 0 50% 50%'
        }
      }
    },
    selectionEndHandle() {
      const rects = this.selectionState?.rects
      const last = rects?.[rects.length - 1]
      if (!last) return null
      const hitW = 40
      const hitH = last.height + 28
      const x = last.left + last.width
      const y = last.top
      return {
        hitStyle: {
          left: `${Math.round(x - 10)}px`,
          top: `${Math.round(y)}px`,
          width: `${hitW}px`,
          height: `${Math.round(hitH)}px`
        },
        barStyle: {
          left: '9px',
          top: '0px',
          width: '2px',
          height: `${Math.round(last.height)}px`
        },
        knobStyle: {
          left: '9px',
          top: `${Math.round(last.height - 2)}px`,
          width: '15px',
          height: '15px',
          borderRadius: '0 50% 50% 50%'
        }
      }
    },
    selectionPopupStyle() {
      if (!this.selectionState?.anchor) return {}
      const { top, bottom, centerX } = this.selectionState.anchor
      const margin = 10
      const popupHeight = this.aiAskEnabled && this.selectionMoreOpen ? 78 : 40
      const maxWidth = window.innerWidth - margin * 2
      const half = Math.min(165, maxWidth / 2)
      const placeAbove = top > popupHeight + 56
      const y = placeAbove ? Math.max(margin, top - popupHeight - 10) : Math.min(window.innerHeight - popupHeight - 40, bottom + 24)
      const x = Math.min(window.innerWidth - margin - half, Math.max(margin + half, centerX))
      return {
        top: `${Math.round(y)}px`,
        left: `${Math.round(x)}px`,
        transform: 'translateX(-50%)',
        maxWidth: `${Math.round(maxWidth)}px`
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
      this.rerenderHighlights()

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
      this.clearSelection()
      // the reader turned the page themselves (a swipe, tap, volume key or the
      // table of contents), not a resize or our own following: the audio
      // pauses and moves along with the pages
      const isResize = Date.now() - (this.resizedAt || 0) < RESIZE_SETTLE_MS
      if (this.readAlong && !isResize && !this.readAlongNavigating && !this.inittingDisplay && Date.now() - this.readAlongLastUserActionAt < READALONG_USER_ACTION_MS) {
        this.readAlongOnUserPaged()
      }
      if (this.inittingDisplay) {
        console.log(`[EpubReader] relocated but initting display ${location.start.cfi}`)
        return
      }
      this.currentLocationNum = location.start.location
      if (this.readAlong) this.readAlongEmitPageTime()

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
      this.pageSize = { width: window.innerWidth, height: window.innerHeight - this.readerHeightOffset }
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

          patchSnapper(reader.rendition.manager.snapper, {
            onSwipe: () => this.readAlongNoteUserAction(true),
            // the menu covers part of the page: a swipe only closes it (Reader)
            canSwipe: () => !this.showingToolbar
          })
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
        // epub.js 0.3.88 does not forward touchmove/touchcancel on rendition, so
        // bind them directly on each rendered chapter document
        reader.rendition.hooks.content.register((contents) => {
          contents.document.addEventListener('touchmove', (event) => this.$emit('touchmove', event), { passive: true })
          contents.document.addEventListener(
            'touchcancel',
            (event) => {
              // slide a half-dragged page back into place
              reader.rendition?.manager?.snapper?.onTouchEnd()
              this.$emit('touchcancel', event)
            },
            { passive: true }
          )
        })

        // load persisted reader highlights
        this.loadHighlights()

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
        this.applyHighlights()

        if (this.readAlongItems.length) {
          if (readAlongStartIndex >= 0) await this.readAlongShow(readAlongStartIndex)
          this.initReadAlong()
          this.readAlongEmitPageTime()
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
    /** Tells the player bar where the page on screen is on the audio timeline. */
    readAlongEmitPageTime() {
      if (!this.readAlongItems.length) return
      let index = this.readAlongFirstVisibleIndex()
      if (index < 0) index = this.readAlongFirstIndexAfterPage()
      if (index >= 0) this.$emit('read-along-page-time', this.readAlongItems[index].start)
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
          this.$emit('read-along-audio-time', this.readAlongItems[index].start)
          await this.readAlongShow(index)
        } catch (error) {
          console.error('[EpubReader] moving the audio along with the page failed', error)
        }
      })
    },
    /**
     * Moves the audio and the page to a time. `remember` keeps the position from
     * before for readAlongReturn. Waits for page turns that are still being handled.
     */
    readAlongGoToTime(time, remember = false) {
      this.readAlongPaging = (this.readAlongPaging || Promise.resolve()).then(async () => {
        const index = Math.max(0, this.readAlongIndexAt(time))
        const item = this.readAlongItems[index]
        if (!item) return
        try {
          if (this.readAlongSessionMatches) {
            if (remember && !this.readAlongReturnTo) {
              const { value } = await AbsAudioPlayer.getCurrentTime()
              this.readAlongReturnTo = { time: Number(value) || 0, wasPlaying: this.$store.state.playerIsPlaying }
            }
            await AbsAudioPlayer.seek({ value: time })
            this.$emit('read-along-audio-time', time)
            this.readAlongUserMoved = false
            await this.readAlongShow(index)
          } else {
            await this.readAlongDisplay(`${item.href}#${item.id}`)
          }
        } catch (error) {
          console.error('[EpubReader] going to an audio time failed', error)
        }
      })
      return this.readAlongPaging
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
    /** A long press on the page (from Reader): open the selection popup for the text under the finger. */
    openSelectionAt(target, clientPoint) {
      const contents = this.rendition?.getContents().find((c) => c.document === target?.ownerDocument)
      if (!contents) return false

      const doc = contents.document
      const range = this.wordRangeAtPoint(doc, clientPoint, target)
      if (!range) return false

      const text = range.toString().trim()
      if (!text) return false

      const cfiRange = this.safeCfiFromRange(contents, range)
      const existingHighlight = cfiRange ? this.findOverlappingHighlight(cfiRange) : null
      let activeRange = range
      let activeText = text
      let activeCfi = cfiRange
      let isSentence = false

      // If the user long-pressed on an existing highlight, select that highlight so they can copy or remove it
      if (existingHighlight) {
        const hlRange = this.safeRangeFromCfi(contents, existingHighlight.cfiRange)
        if (hlRange && hlRange.toString().trim()) {
          activeRange = hlRange
          activeText = hlRange.toString().trim()
          activeCfi = existingHighlight.cfiRange
          isSentence = true
        }
      }

      const sentenceInfo = this.findSentenceForRange(contents, activeRange, target)
      const canExpandSentence = !isSentence && !!sentenceInfo.range && sentenceInfo.text.length > activeText.length

      this.selectionMoreOpen = false
      this.applySelectionRange(contents, activeRange, target, { existingHighlight, forceNoExpand: isSentence })
      return true
    },
    /** Recomputes all derived selection metadata (rects, CFI, sentences, X-Ray match) for `range`. */
    applySelectionRange(contents, range, fallbackTarget = null, { existingHighlight = undefined, forceNoExpand = false } = {}) {
      const text = range.toString().trim()
      if (!text) return false
      const cfiRange = this.safeCfiFromRange(contents, range)
      const hl = existingHighlight !== undefined ? existingHighlight : cfiRange ? this.findOverlappingHighlight(cfiRange) : null
      const startSentence = this.findSentenceForRange(contents, range, fallbackTarget)
      const endSentence = this.findSentenceForNode(contents, range.endContainer)
      const canExpandSentence = !forceNoExpand && !!startSentence.range && startSentence.text.length > text.length

      this.selectionState = {
        contents,
        range,
        sentenceRange: startSentence.range,
        sentenceIndex: startSentence.readAlongIndex,
        sentenceId: startSentence.sentenceId,
        endSentenceId: endSentence?.sentenceId || startSentence.sentenceId,
        text,
        cfiRange,
        highlightId: hl?.id || null,
        xrayEntity: this.findMatchingXrayEntity(text),
        canExpandSentence,
        ...this.measureRange(contents, range)
      }
      return true
    },
    findSentenceForNode(contents, node) {
      const href = this.book?.spine?.get(contents.sectionIndex)?.href
      const startEl = node?.nodeType === 1 ? node : node?.parentElement
      for (let el = startEl; el && el.nodeType === 1; el = el.parentElement) {
        const index = el.id ? this.readAlongIndexById?.get(`${href}#${el.id}`) : undefined
        if (index !== undefined) {
          return { readAlongIndex: index, sentenceId: `${href}#${el.id}` }
        }
      }
      return null
    },
    startHandleDrag(side, event) {
      const s = this.selectionState
      if (!s?.range || !s?.contents) return
      this.draggingHandle = side
      this.selectionMoreOpen = false
      // Anchor the opposite boundary while the user drags this handle
      this.dragAnchor =
        side === 'start'
          ? { container: s.range.endContainer, offset: s.range.endOffset }
          : { container: s.range.startContainer, offset: s.range.startOffset }

      window.addEventListener('touchmove', this.onHandleDragMove, { passive: false })
      window.addEventListener('touchend', this.onHandleDragEnd)
      window.addEventListener('touchcancel', this.onHandleDragEnd)
      window.addEventListener('mousemove', this.onHandleDragMove)
      window.addEventListener('mouseup', this.onHandleDragEnd)
    },
    onHandleDragMove(event) {
      if (!this.draggingHandle || !this.selectionState?.contents || !this.dragAnchor) return
      if (event.cancelable) event.preventDefault()

      const pt = event.touches?.[0] || event.changedTouches?.[0] || event
      if (pt.clientX === undefined || pt.clientY === undefined) return

      const contents = this.selectionState.contents
      const doc = contents.document
      const frame = contents.window?.frameElement
      const offset = frame ? frame.getBoundingClientRect() : { left: 0, top: 0 }

      // Aim slightly above the teardrop knob so the finger doesn't hide the line being selected
      const iframeX = pt.clientX - offset.left
      const iframeY = pt.clientY - 18 - offset.top
      const wordRange = this.wordRangeAtPoint(doc, { x: iframeX, y: iframeY }, null)
      if (!wordRange) return

      try {
        const anchorRange = doc.createRange()
        anchorRange.setStart(this.dragAnchor.container, this.dragAnchor.offset)
        anchorRange.collapse(true)

        const nextRange = doc.createRange()
        // anchorRange is collapsed (start === end), so START_TO_START compares word.start vs anchor
        // and END_TO_END compares word.end vs anchor
        const cmpStart = wordRange.compareBoundaryPoints(Range.START_TO_START, anchorRange)
        const cmpEnd = wordRange.compareBoundaryPoints(Range.END_TO_END, anchorRange)

        if (cmpEnd <= 0) {
          // Dragged word is before (or ends at) anchor -> expand backward to start of word
          nextRange.setStart(wordRange.startContainer, wordRange.startOffset)
          nextRange.setEnd(this.dragAnchor.container, this.dragAnchor.offset)
        } else if (cmpStart >= 0) {
          // Dragged word is after (or starts at) anchor -> expand forward to end of word
          nextRange.setStart(this.dragAnchor.container, this.dragAnchor.offset)
          nextRange.setEnd(wordRange.endContainer, wordRange.endOffset)
        } else {
          // Dragged onto the word containing the anchor -> select that word
          nextRange.setStart(wordRange.startContainer, wordRange.startOffset)
          nextRange.setEnd(wordRange.endContainer, wordRange.endOffset)
        }

        if (nextRange.toString().trim()) {
          this.applySelectionRange(contents, nextRange)
        }
      } catch {
        // ignore transient boundary errors when finger moves outside text flow
      }
    },
    onHandleDragEnd() {
      this.draggingHandle = null
      this.dragAnchor = null
      window.removeEventListener('touchmove', this.onHandleDragMove)
      window.removeEventListener('touchend', this.onHandleDragEnd)
      window.removeEventListener('touchcancel', this.onHandleDragEnd)
      window.removeEventListener('mousemove', this.onHandleDragMove)
      window.removeEventListener('mouseup', this.onHandleDragEnd)
    },
    findMatchingXrayEntity(selectedText) {
      if (!this.xrayEntries?.length || !selectedText) return null
      const cleaned = selectedText.trim().replace(/^[^\p{L}\p{N}]+|[^\p{L}\p{N}]+$/gu, '')
      const norm = cleaned.toLowerCase()
      if (norm.length < 2) return null

      // 1. Exact match against entity name or alias
      for (const entry of this.xrayEntries) {
        const names = [entry.name, ...(entry.aliases || [])].map((n) => String(n || '').trim().toLowerCase())
        if (names.includes(norm)) return entry
      }

      // 2. Single-word match against a non-stopword token inside a multi-word entity name/alias
      const STOP_WORDS = new Set([
        'the', 'and', 'for', 'from', 'with', 'that', 'this', 'his', 'her', 'its', 'was', 'are', 'not', 'but',
        'old', 'new', 'one', 'two', 'all', 'out', 'who', 'man', 'mrs', 'sir', 'lord', 'lady',
        'van', 'der', 'den', 'het', 'een', 'met', 'voor', 'naar', 'les', 'des', 'von', 'und', 'die', 'das'
      ])
      const looksProperNoun = /^\p{Lu}/u.test(cleaned)
      if (!norm.includes(' ') && !STOP_WORDS.has(norm) && (norm.length >= 4 || (norm.length >= 3 && looksProperNoun))) {
        for (const entry of this.xrayEntries) {
          const names = [entry.name, ...(entry.aliases || [])]
          for (const n of names) {
            const tokens = String(n || '').toLowerCase().split(/[^\p{L}\p{N}]+/u).filter(Boolean)
            if (tokens.includes(norm)) return entry
          }
        }
      }
      return null
    },
    selectionOpenXray() {
      const entity = this.selectionState?.xrayEntity
      this.clearSelection()
      if (entity) this.$emit('open-xray', entity)
    },
    selectionAskAction(mode, autoRun) {
      const s = this.selectionState
      if (!s) return
      const payload = {
        mode,
        autoRun: Boolean(autoRun),
        selection: {
          text: s.text,
          sentenceId: s.sentenceId || null,
          startSentenceId: s.sentenceId || null,
          endSentenceId: s.endSentenceId || s.sentenceId || null
        }
      }
      this.clearSelection()
      this.$emit('open-ask', payload)
    },
    clearSelection() {
      this.onHandleDragEnd()
      this.selectionMoreOpen = false
      if (this.selectionState) this.selectionState = null
    },
    hasActiveSelection() {
      return !!this.selectionState
    },
    /** Returns all available position signals so the sidecar uses the most precise one (sentence -> cfi -> time -> fraction). */
    async getCurrentPosition() {
      const pos = {}
      if (this.readAlong && this.readAlongCurrent >= 0 && this.readAlongItems[this.readAlongCurrent]) {
        const item = this.readAlongItems[this.readAlongCurrent]
        pos.sentence = `${item.href}#${item.id}`
      }
      const cfi = this.rendition?.currentLocation()?.start?.cfi || this.currentLocationCfi
      if (cfi && String(cfi).startsWith('epubcfi')) {
        pos.cfi = cfi
      }
      if (this.readAlongSessionMatches) {
        const { value } = await AbsAudioPlayer.getCurrentTime().catch(() => ({}))
        if (Number.isFinite(Number(value))) pos.time = Number(value)
      }
      pos.fraction = Math.max(0, Math.min(1, (this.progress || 0) / 100))
      return pos
    },
    selectionPlayFromHere() {
      const idx = this.selectionState?.sentenceIndex
      this.clearSelection()
      if (idx !== undefined && idx >= 0) {
        this.readAlongPlayFrom(idx)
      }
    },
    selectionExpandToSentence() {
      const s = this.selectionState
      if (!s?.sentenceRange) return
      this.selectionMoreOpen = false
      this.applySelectionRange(s.contents, s.sentenceRange, null, { forceNoExpand: true })
    },
    async selectionCopy() {
      const text = this.selectionState?.text
      this.clearSelection()
      if (!text) return
      try {
        await this.$copyToClipboard(text)
        this.$toast.success('Copied')
      } catch (error) {
        console.error('[EpubReader] copy failed', error)
      }
    },
    selectionToggleHighlight() {
      const s = this.selectionState
      if (!s?.cfiRange) return
      if (s.highlightId) {
        this.removeHighlight(s.highlightId)
      } else {
        this.addHighlight(s.cfiRange, s.text)
      }
      this.clearSelection()
    },
    wordRangeAtPoint(doc, clientPoint, fallbackTarget) {
      let caretRange = null
      if (clientPoint && typeof doc.caretRangeFromPoint === 'function') {
        caretRange = doc.caretRangeFromPoint(clientPoint.x, clientPoint.y)
      } else if (clientPoint && typeof doc.caretPositionFromPoint === 'function') {
        const pos = doc.caretPositionFromPoint(clientPoint.x, clientPoint.y)
        if (pos?.offsetNode) {
          caretRange = doc.createRange()
          caretRange.setStart(pos.offsetNode, pos.offset)
          caretRange.collapse(true)
        }
      }

      if (caretRange && caretRange.startContainer.nodeType === 3) {
        const textNode = caretRange.startContainer
        const value = textNode.nodeValue || ''
        if (value.trim()) {
          let start = Math.min(caretRange.startOffset, Math.max(0, value.length - 1))
          const isWordChar = (ch) => /[\p{L}\p{N}’'-]/u.test(ch)
          // if the tap landed on a space/punctuation, nudge left once
          if (start > 0 && !isWordChar(value[start]) && isWordChar(value[start - 1])) start--
          let end = start
          while (start > 0 && isWordChar(value[start - 1])) start--
          while (end < value.length && isWordChar(value[end])) end++
          if (end > start) {
            const r = doc.createRange()
            r.setStart(textNode, start)
            r.setEnd(textNode, end)
            return r
          }
        }
      }

      // Fallback: select the sentence span or target element text
      const el = fallbackTarget?.nodeType === 1 ? fallbackTarget : fallbackTarget?.parentElement
      if (el && el.textContent?.trim()) {
        const r = doc.createRange()
        r.selectNodeContents(el)
        return r
      }
      return null
    },
    findSentenceForRange(contents, range, fallbackTarget) {
      const doc = contents.document
      const href = this.book.spine.get(contents.sectionIndex)?.href
      const startNode = range.startContainer.nodeType === 1 ? range.startContainer : range.startContainer.parentElement

      // 1. Check read-along sentence span ancestry first (exact unit used by sync.json)
      for (let el = startNode || fallbackTarget; el && el.nodeType === 1; el = el.parentElement) {
        const index = el.id ? this.readAlongIndexById?.get(`${href}#${el.id}`) : undefined
        if (index !== undefined) {
          const r = doc.createRange()
          r.selectNodeContents(el)
          return { readAlongIndex: index, sentenceId: `${href}#${el.id}`, range: r, text: r.toString().trim() }
        }
      }

      // 2. Fallback for plain EPUBs: expand across inline tags (<em>, <a>, etc.) within the enclosing block
      const block = startNode?.closest?.('p, li, blockquote, h1, h2, h3, h4, h5, h6, div')
      if (block && range.startContainer.nodeType === 3) {
        const nodes = []
        let full = ''
        let selStart = -1
        let selEnd = -1
        const walker = doc.createTreeWalker(block, 4 /* NodeFilter.SHOW_TEXT */)
        let n
        while ((n = walker.nextNode())) {
          const text = n.nodeValue || ''
          const base = full.length
          if (n === range.startContainer) selStart = base + range.startOffset
          if (n === range.endContainer) selEnd = base + range.endOffset
          nodes.push({ node: n, start: base, end: base + text.length })
          full += text
        }
        if (selStart >= 0) {
          if (selEnd < selStart) selEnd = selStart
          let start = selStart
          let end = selEnd
          while (start > 0 && !/[.!?]["”’)\]]*\s/.test(full.slice(Math.max(0, start - 3), start))) start--
          while (start < full.length && /\s/.test(full[start])) start++
          while (end < full.length && !/[.!?]/.test(full[end])) end++
          while (end < full.length && /[.!?]["”’)\]]/.test(full.slice(end, end + 2))) end++
          if (end < full.length && /[.!?]/.test(full[end])) end++
          const locate = (offset, preferEnd) => {
            for (const entry of nodes) {
              if (preferEnd ? offset <= entry.end : offset < entry.end) {
                return { node: entry.node, offset: Math.max(0, Math.min(entry.node.nodeValue.length, offset - entry.start)) }
              }
            }
            const last = nodes[nodes.length - 1]
            return last ? { node: last.node, offset: last.node.nodeValue.length } : null
          }
          const sPos = locate(start, false)
          const ePos = locate(end, true)
          if (sPos && ePos && end > start) {
            const r = doc.createRange()
            r.setStart(sPos.node, sPos.offset)
            r.setEnd(ePos.node, ePos.offset)
            return { readAlongIndex: -1, sentenceId: null, range: r, text: r.toString().trim() }
          }
        }
      }

      return { readAlongIndex: -1, sentenceId: null, range: null, text: '' }
    },
    measureRange(contents, range) {
      const frame = contents.window?.frameElement
      const offset = frame ? frame.getBoundingClientRect() : { left: 0, top: 0 }
      const rawRects = Array.from(range.getClientRects()).filter((r) => r.width > 0 && r.height > 0)
      const mapped = rawRects.map((r) => ({
        left: r.left + offset.left,
        top: r.top + offset.top,
        width: r.width,
        height: r.height
      }))
      // Keep only rects visible on the current paginated column so sentences wrapping
      // to the next page don't skew the popup anchor or draw overlays off-screen
      const visible = mapped.filter((r) => r.left + r.width > 0 && r.left < window.innerWidth && r.top + r.height > 0 && r.top < window.innerHeight)
      const rects = visible.length ? visible : mapped
      const fallback = range.getBoundingClientRect()
      const box = rects.length
        ? rects.reduce(
            (acc, r) => ({
              left: Math.min(acc.left, r.left),
              right: Math.max(acc.right, r.left + r.width),
              top: Math.min(acc.top, r.top),
              bottom: Math.max(acc.bottom, r.top + r.height)
            }),
            { left: Infinity, right: -Infinity, top: Infinity, bottom: -Infinity }
          )
        : {
            left: fallback.left + offset.left,
            right: fallback.right + offset.left,
            top: fallback.top + offset.top,
            bottom: fallback.bottom + offset.top
          }
      return {
        rects,
        anchor: {
          top: box.top,
          bottom: box.bottom,
          centerX: (box.left + box.right) / 2
        }
      }
    },
    safeCfiFromRange(contents, range) {
      try {
        return contents.cfiFromRange(range)
      } catch {
        return null
      }
    },
    safeRangeFromCfi(contents, cfiRange) {
      try {
        return contents.range(cfiRange)
      } catch {
        return null
      }
    },
    highlightStyles() {
      return {
        fill: this.isLightTheme ? '#60a5fa' : '#fbbf24',
        'fill-opacity': this.isLightTheme ? '0.35' : '0.28',
        'mix-blend-mode': 'normal',
        'pointer-events': 'none'
      }
    },
    loadHighlights() {
      try {
        const raw = localStorage.getItem(this.highlightsStorageKey)
        const parsed = raw ? JSON.parse(raw) : []
        this.highlights = Array.isArray(parsed) ? parsed : []
      } catch {
        this.highlights = []
      }
    },
    saveHighlights() {
      try {
        localStorage.setItem(this.highlightsStorageKey, JSON.stringify(this.highlights))
      } catch (error) {
        console.error('[EpubReader] saving highlights failed', error)
      }
    },
    applyHighlights() {
      if (!this.rendition?.annotations) return
      const styles = this.highlightStyles()
      for (const h of this.highlights) {
        try {
          this.rendition.annotations.add('highlight', h.cfiRange, { id: h.id }, null, 'reader-highlight', styles)
        } catch {
          // ignore stale CFIs from a replaced epub
        }
      }
    },
    rerenderHighlights() {
      if (!this.rendition?.annotations) return
      for (const h of this.highlights) {
        try {
          this.rendition.annotations.remove(h.cfiRange, 'highlight')
        } catch {}
      }
      this.applyHighlights()
    },
    addHighlight(cfiRange, text) {
      if (this.highlights.some((h) => h.cfiRange === cfiRange)) return
      const item = { id: `hl-${Date.now()}-${Math.random().toString(36).slice(2, 7)}`, cfiRange, text, createdAt: Date.now() }
      this.highlights.push(item)
      this.saveHighlights()
      try {
        this.rendition?.annotations?.add('highlight', cfiRange, { id: item.id }, null, 'reader-highlight', this.highlightStyles())
      } catch (error) {
        console.error('[EpubReader] adding highlight annotation failed', error)
      }
    },
    removeHighlight(id) {
      const idx = this.highlights.findIndex((h) => h.id === id)
      if (idx === -1) return
      const [removed] = this.highlights.splice(idx, 1)
      this.saveHighlights()
      try {
        this.rendition?.annotations?.remove(removed.cfiRange, 'highlight')
      } catch {}
    },
    findOverlappingHighlight(cfiRange) {
      if (!this.highlights.length) return null
      const compare = new ePub.CFI()
      const rangeBounds = (cfi) => {
        const m = /^epubcfi\((.+)\)$/.exec(cfi)
        if (!m) return null
        const parts = m[1].split(',')
        if (parts.length < 3) return { start: cfi, end: cfi }
        return { start: `epubcfi(${parts[0]}${parts[1]})`, end: `epubcfi(${parts[0]}${parts[2]})` }
      }
      const target = rangeBounds(cfiRange)
      if (!target) return null
      for (const h of this.highlights) {
        if (h.cfiRange === cfiRange) return h
        const b = rangeBounds(h.cfiRange)
        if (!b) continue
        try {
          if (compare.compare(target.start, b.end) <= 0 && compare.compare(target.end, b.start) >= 0) {
            return h
          }
        } catch {
          // ignore malformed CFI comparison
        }
      }
      return null
    },
    /** Legacy helper kept for direct calls: play from the sentence under a DOM node. */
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
      // not while a finger drags the page: following would pull it away
      if (this.rendition?.manager?.snapper?.dragAxis === 'x') return
      if (this.readAlongTicking || this.inittingDisplay || !this.readAlongItems.length || !this.readAlongSessionMatches) return
      this.readAlongTicking = true
      try {
        const { value } = await AbsAudioPlayer.getCurrentTime()
        this.$emit('read-along-audio-time', Number(value) || 0)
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
    /**
     * Fits the pages to the window. The status bar comes and goes with the menu,
     * which changes the window height: that must not lay out the pages again,
     * because the text would move to another page.
     */
    refreshUI() {
      if (!this.rendition?.resize) return
      const width = window.innerWidth
      const height = window.innerHeight - this.readerHeightOffset
      if (width === this.pageSize?.width && (height === this.pageSize.height || this.showingToolbar)) return
      this.pageSize = { width, height }
      this.resizedAt = Date.now()
      this.rendition.resize(width, height)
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
    this.onHandleDragEnd()
    clearInterval(this.readAlongTimer)
    clearTimeout(this.menuClosedTimer)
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
