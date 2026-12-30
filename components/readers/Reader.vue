<template>
  <div v-if="show" :data-theme="ereaderTheme" class="group fixed top-0 left-0 right-0 layout-wrapper w-full z-40 pt-8 data-[theme=black]:bg-black data-[theme=black]:text-white data-[theme=dark]:bg-[#232323] data-[theme=dark]:text-white data-[theme=light]:bg-white data-[theme=light]:text-black" :class="{ 'reader-player-open': isPlayerOpen && !isEpub }">
    <!-- toolbar -->
    <div class="w-full px-2 fixed top-0 left-0 z-30 transition-transform bg-bg text-fg" :class="`${showingToolbar ? 'translate-y-0' : '-translate-y-36'} ${isIos ? 'pt-14 h-36' : 'pt-10 h-32'}`" :style="{ boxShadow: showingToolbar ? '0px 8px 8px #11111155' : '' }" @touchstart.stop @mousedown.stop @touchend.stop @mouseup.stop>
      <div class="flex items-center justify-between gap-2 mb-1.5 min-h-[36px]">
        <button type="button" class="inline-flex mx-1 flex-none" @click.stop="show = false">
          <span class="material-symbols text-3xl text-fg">chevron_left</span>
        </button>

        <div
          v-if="isEpub && canSwitchToAudio"
          class="inline-flex items-center p-0.5 rounded-full border border-fg/15 bg-fg/5 text-xs font-medium flex-none"
        >
          <button
            type="button"
            class="inline-flex items-center gap-1 px-2.5 py-1 rounded-full text-fg-muted transition-colors"
            @click.stop="switchToCoverView"
          >
            <span class="material-symbols text-sm leading-none">headphones</span>
            <span>Cover</span>
          </button>
          <button
            type="button"
            class="inline-flex items-center gap-1 px-2.5 py-1 rounded-full bg-fg/15 text-fg transition-colors"
          >
            <span class="material-symbols text-sm leading-none">{{ readAlong ? 'chrome_reader_mode' : 'auto_stories' }}</span>
            <span>Text</span>
          </button>
        </div>
        <div v-else class="flex-grow" />

        <div class="flex items-center flex-none">
          <button v-if="canShowLectern" type="button" class="inline-flex mx-1.5" @click.stop="clickLecternBtn">
            <span class="material-symbols text-2xl text-amber-400">auto_awesome</span>
          </button>
          <button v-if="isComic || isEpub" type="button" class="inline-flex mx-1.5" @click.stop="clickTOCBtn">
            <span class="material-symbols text-2xl text-fg">format_list_bulleted</span>
          </button>
          <button v-if="isEpub" type="button" class="inline-flex mx-1.5" @click.stop="clickSettingsBtn">
            <span class="material-symbols text-2xl text-fg">settings</span>
          </button>
          <button v-if="comicHasMetadata" type="button" class="inline-flex mx-1.5" @click.stop="clickMetadataBtn">
            <span class="material-symbols text-2xl text-fg">more</span>
          </button>
        </div>
      </div>

      <div class="flex items-center justify-center gap-2 px-3">
        <p class="text-center text-sm text-fg-muted truncate">{{ title }}</p>
        <button
          v-if="readAlong && !showReadAlongBar && readAlongReturnTime !== null"
          type="button"
          class="inline-flex items-center px-2 py-0.5 rounded-full border border-fg/25 text-xs text-fg flex-none"
          @click.stop="clickReadAlongReturn"
        >
          <span class="material-symbols text-base text-fg mr-1 leading-none">undo</span>
          {{ $secondsToTimestamp(readAlongReturnTime) }}
        </button>
      </div>
    </div>

    <!-- ereader -->
    <component v-if="readerComponentName" ref="readerComponent" :is="readerComponentName" :url="ebookUrl" :library-item="selectedLibraryItem" :is-local="isLocal" :keep-progress="keepProgress" :read-along="readAlong" :start-audio="readAlongStartAudio" :showing-toolbar="showingToolbar" :xray-entries="xrayEntries" :ai-ask-enabled="aiAskEnabled" @read-along-return="readAlongReturnTime = $event" @read-along-page-time="readAlongPageTime = $event" @read-along-audio-time="readAlongAudioTime = $event" @open-xray="openXrayEntity" @open-ask="openAskSelection" @touchstart="touchstart" @touchmove="touchmove" @touchcancel="touchcancel" @touchend="touchend" @loaded="readerLoaded" @hook:mounted="readerMounted" />

    <!-- read-along: page and audio controls below the text -->
    <readers-read-along-bar
      v-if="showReadAlongBar"
      :time="readAlongTime"
      :duration="audioDuration"
      :return-time="readAlongReturnTime"
      :chapters="audioChapters"
      :playing="isThisBookInPlayer && $store.state.playerIsPlaying"
      :can-jump="isThisBookInPlayer"
      :loading="$store.state.playerIsStartingPlayback"
      :expanded="showingToolbar"
      :full-screen="readAlongFullScreen"
      @update:fullScreen="setReadAlongFullScreen"
      @open-menu="showToolbar"
      @close-menu="hideToolbar"
      @prev="prev"
      @next="next"
      @play-pause="clickReadAlongPlayPause"
      @return="clickReadAlongReturn"
      @seek="$refs.readerComponent.readAlongGoToTime($event, true)"
      @jump="clickReadAlongJump"
    />

    <!-- Tap-to-show Listen bar when reading silently on a book with audio -->
    <div
      v-if="isEpub && canSwitchToAudio && !isThisBookInPlayer && !showReadAlongBar"
      class="w-full fixed bottom-0 left-0 right-0 z-30 transition-transform bg-bg text-fg border-t border-fg/10 px-4 pt-3 pb-5 flex items-center justify-between gap-3"
      :class="showingToolbar ? 'translate-y-0' : 'translate-y-32'"
      :style="{ boxShadow: showingToolbar ? '0px -6px 12px #11111144' : '' }"
      @touchstart.stop
      @mousedown.stop
      @touchend.stop
      @mouseup.stop
    >
      <div class="flex items-center gap-2.5 min-w-0">
        <span class="material-symbols text-2xl text-fg-muted flex-none">headphones</span>
        <div class="min-w-0">
          <p class="text-sm font-medium truncate">{{ readAlong ? 'Read along ready' : 'Audiobook available' }}</p>
          <p class="text-xs text-fg-muted truncate">{{ readAlong ? 'Start narrating from this page' : 'Listen while you read' }}</p>
        </div>
      </div>
      <button
        type="button"
        class="inline-flex items-center gap-1 px-4 py-2 rounded-full bg-success text-white text-xs font-semibold flex-none shadow-sm"
        @click.stop="clickListenFromReader"
      >
        <span class="material-symbols text-lg fill leading-none">play_arrow</span>
        <span>Listen</span>
      </button>
    </div>

    <!-- Auto-recap banner when returning to a book after N days -->
    <lectern-recap-banner :visible="showRecapBanner && !showingToolbar && !showLecternModal" :days-ago="recapBannerDays" :theme="ereaderTheme" @open="openRecapFromBanner" @dismiss="dismissRecapBanner" />

    <!-- Lectern AI companion bottom sheet (Recap, X-Ray, Ask) -->
    <lectern-companion-sheet
      v-model="showLecternModal"
      :item-id="lecternItemId"
      :title="title"
      :position="lecternPosition"
      :last-read-at="lecternLastReadAt"
      :progress="lecternProgress"
      :theme="ereaderTheme"
      :initial-tab="lecternInitialTab"
      :focus-entity-id="lecternFocusEntityId"
      :ask-context="lecternAskContext"
      @xray-loaded="onXrayLoaded"
    />

    <!-- table of contents modal -->
    <modals-fullscreen-modal v-model="showTOCModal" :theme="ereaderTheme">
      <div class="flex items-end justify-between h-20 px-4 pb-2">
        <h1 class="text-lg">{{ $strings.HeaderTableOfContents }}</h1>
        <button class="flex" @click.stop="showTOCModal = false">
          <span class="material-symbols">close</span>
        </button>
      </div>

      <!-- chapters list -->
      <div class="w-full overflow-y-auto overflow-x-hidden h-full max-h-[calc(100vh-85px)]">
        <div class="w-full h-full px-4">
          <ul>
            <li v-for="chapter in chapters" :key="chapter.id" class="py-1">
              <a :href="chapter.href" class="opacity-80 hover:opacity-100" @click.prevent="goToChapter(chapter.href)">{{ chapter.label }}</a>
              <ul v-if="chapter.subitems.length">
                <li v-for="subchapter in chapter.subitems" :key="subchapter.id" class="py-1 pl-4">
                  <a :href="subchapter.href" class="opacity-80 hover:opacity-100" @click.prevent="goToChapter(subchapter.href)">{{ subchapter.label }}</a>
                </li>
              </ul>
            </li>
          </ul>
          <div v-if="!chapters.length" class="flex h-full items-center justify-center">
            <p class="text-xl">{{ $strings.MessageNoChapters }}</p>
          </div>
        </div>
      </div>
    </modals-fullscreen-modal>

    <!-- ereader settings modal -->
    <modals-fullscreen-modal v-model="showSettingsModal" :theme="ereaderTheme" threeQuartersScreen>
      <div style="box-shadow: 0px -8px 8px #11111155">
        <div class="flex items-end justify-between h-14 px-4 pb-2 mb-6">
          <h1 class="text-lg">{{ $strings.HeaderEreaderSettings }}</h1>
          <button class="flex" @click="showSettingsModal = false">
            <span class="material-symbols">close</span>
          </button>
        </div>
        <div class="w-full overflow-y-auto overflow-x-hidden h-[calc(75vh-85px)] min-h-[320px] short:min-h-0 short:h-[calc(100vh-85px)]">
          <div class="w-full h-full px-4">
            <div class="flex items-center mb-6">
              <div class="w-32">
                <p class="text-sm">{{ $strings.LabelTheme }}</p>
              </div>
              <ui-toggle-btns v-model="ereaderSettings.theme" name="theme" :items="themeItems" @input="settingsUpdated" />
            </div>
            <div class="flex items-center mb-6">
              <div class="w-32">
                <p class="text-sm">{{ $strings.LabelFontFamily }}</p>
              </div>
              <ui-toggle-btns v-model="ereaderSettings.font" name="font" :items="fontItems" @input="settingsUpdated" />
            </div>
            <div class="flex items-center mb-6">
              <div class="w-32">
                <p class="text-sm">{{ $strings.LabelFontScale }}</p>
              </div>
              <ui-range-input v-model="ereaderSettings.fontScale" :min="5" :max="300" :step="5" input-width="180px" @input="settingsUpdated" />
            </div>
            <div class="flex items-center mb-6">
              <div class="w-32">
                <p class="text-sm">{{ $strings.LabelLineSpacing }}</p>
              </div>
              <ui-range-input v-model="ereaderSettings.lineSpacing" :min="100" :max="300" :step="5" input-width="180px" @input="settingsUpdated" />
            </div>
            <div class="flex items-center mb-6">
              <div class="w-32">
                <p class="text-sm">{{ $strings.LabelFontBoldness }}</p>
              </div>
              <ui-range-input v-model="ereaderSettings.textStroke" :min="0" :max="300" :step="5" input-width="180px" @input="settingsUpdated" />
            </div>
            <div class="flex items-center mb-6">
              <div class="w-32">
                <p class="text-sm">{{ $strings.LabelLayout }}</p>
              </div>
              <ui-toggle-btns v-model="ereaderSettings.spread" name="spread" :items="spreadItems" @input="settingsUpdated" />
            </div>
            <div class="flex items-center mb-6">
              <div class="w-32">
                <p class="text-sm">{{ $strings.LabelNavigateWithVolume }}</p>
              </div>
              <ui-toggle-btns v-model="ereaderSettings.navigateWithVolume" name="navigate-volume" :items="navigateWithVolumeItems" @input="settingsUpdated" />
            </div>
            <div class="flex items-center mb-6">
              <div class="w-32">
                <p class="text-sm">{{ $strings.LabelNavigateWithVolumeWhilePlaying }}</p>
              </div>
              <ui-toggle-btns v-model="ereaderSettings.navigateWithVolumeWhilePlaying" name="navigate-volume-playing" :items="onOffToggleButtonItems" @input="settingsUpdated" />
            </div>
            <div class="flex items-center mb-6">
              <div class="w-32">
                <p class="text-sm">{{ $strings.LabelKeepScreenAwake }}</p>
              </div>
              <ui-toggle-btns v-model="ereaderSettings.keepScreenAwake" name="keep-awake" :items="onOffToggleButtonItems" @input="settingsUpdated" />
            </div>
          </div>
        </div>
      </div>
    </modals-fullscreen-modal>
  </div>
</template>

<script>
import { Capacitor } from '@capacitor/core'
import { Haptics, ImpactStyle } from '@capacitor/haptics'
import { VolumeButtons } from '@capacitor-community/volume-buttons'
import { KeepAwake } from '@capacitor-community/keep-awake'
import { AbsAudioPlayer } from '@/plugins/capacitor'
import { isReadAlongFile } from '@/plugins/readAlong'
import { gestureAxis, isInBottomZone, viewportPoint, SWIPE_DISTANCE } from '@/utils/readerGestures'

// epub tap zones (KOReader style), as fractions of the screen; the bottom one is isInBottomZone
const MENU_ZONE_TOP = 0.15
const PREV_ZONE_WIDTH = 1 / 3
const LONG_PRESS_MS = 500
// how long after a touch the browser may still send its click
const GHOST_CLICK_MS = 400
const GHOST_EVENTS = ['mousedown', 'mouseup', 'click']
const FULL_SCREEN_KEY = 'readAlongFullScreen'

export default {
  data() {
    return {
      touchstartX: 0,
      touchstartY: 0,
      touchendX: 0,
      touchendY: 0,
      touchstartTime: 0,
      touchIdentifier: null,
      touchstartTarget: null,
      touchstartClientPoint: null,
      touchstartPoint: null,
      ignoreClicksUntil: 0,
      touchendTarget: null,
      touchendPoint: null,
      touchendClientPoint: null,
      longPressTimer: null,
      longPressFired: false,
      // read-along: audio time from before paging, offered as "go back" in the menu
      readAlongReturnTime: null,
      // read-along: audio time of the page on screen and of the player
      readAlongPageTime: null,
      readAlongAudioTime: null,
      readAlongFullScreen: localStorage.getItem(FULL_SCREEN_KEY) === '1',
      showingToolbar: false,
      showTOCModal: false,
      showSettingsModal: false,
      hasLecternWorker: false,
      aiAskEnabled: false,
      showLecternModal: false,
      lecternInitialTab: 'recap',
      lecternFocusEntityId: null,
      lecternAskContext: null,
      lecternPosition: null,
      lecternLastReadAt: null,
      lecternProgress: null,
      xrayEntries: [],
      showRecapBanner: false,
      recapBannerDays: 0,
      comicHasMetadata: false,
      chapters: [],
      isInittingWatchVolume: false,
      ereaderSettings: {
        theme: 'dark',
        font: 'serif',
        fontScale: 100,
        lineSpacing: 115,
        spread: 'auto',
        textStroke: 0,
        navigateWithVolume: 'enabled',
        navigateWithVolumeWhilePlaying: false,
        keepScreenAwake: false
      }
    }
  },
  watch: {
    show: {
      handler(newVal) {
        this.readAlongReturnTime = null
        this.readAlongPageTime = null
        this.readAlongAudioTime = null
        this.showRecapBanner = false
        this.showLecternModal = false
        this.xrayEntries = []
        if (newVal) {
          this.comicHasMetadata = false
          this.registerListeners()
          this.hideToolbar()
          this.initLecternForBook()
        } else {
          this.unregisterListeners()
          this.$showHideStatusBar(true)
        }
      }
    },
    hidesPlayer: {
      immediate: true,
      handler(val) {
        this.$store.commit('setReaderHidesPlayer', val)
      }
    },
    isPlayerOpen(newVal, oldVal) {
      // Closed player
      if (!newVal && oldVal) {
        this.initWatchVolume()
      }
    }
  },
  computed: {
    show: {
      get() {
        return this.$store.state.showReader
      },
      set(val) {
        this.$store.commit('setShowReader', val)
      }
    },
    isIos() {
      return this.$platform === 'ios'
    },
    title() {
      return this.mediaMetadata.title || 'No Title'
    },
    selectedLibraryItem() {
      return this.$store.state.selectedLibraryItem
    },
    media() {
      return this.selectedLibraryItem?.media || null
    },
    mediaMetadata() {
      return this.media?.metadata || {}
    },
    ereaderTheme() {
      if (this.isEpub) return this.ereaderSettings.theme
      return document.documentElement.dataset.theme || 'dark'
    },
    spreadItems() {
      return [
        {
          text: this.$strings.LabelLayoutSinglePage,
          value: 'none'
        },
        {
          text: this.$strings.LabelLayoutAuto,
          value: 'auto'
        }
      ]
    },
    navigateWithVolumeItems() {
      return [
        {
          text: this.$strings.LabelOn,
          value: 'enabled'
        },
        {
          text: this.$strings.LabelNavigateWithVolumeMirrored,
          value: 'mirrored'
        },
        {
          text: this.$strings.LabelOff,
          value: 'none'
        }
      ]
    },
    onOffToggleButtonItems() {
      return [
        {
          text: this.$strings.LabelOn,
          value: true
        },
        {
          text: this.$strings.LabelOff,
          value: false
        }
      ]
    },
    themeItems() {
      return [
        {
          text: this.$strings.LabelThemeBlack,
          value: 'black'
        },
        {
          text: this.$strings.LabelThemeDark,
          value: 'dark'
        },
        {
          text: this.$strings.LabelThemeLight,
          value: 'light'
        }
      ]
    },
    fontItems() {
      return [
        {
          text: this.$strings.LabelFontFamilySans,
          value: 'sans-serif'
        },
        {
          text: this.$strings.LabelFontFamilySerif,
          value: 'serif'
        }
      ]
    },
    readerComponentName() {
      if (this.ebookType === 'epub') return 'readers-epub-reader'
      else if (this.ebookType === 'mobi') return 'readers-mobi-reader'
      else if (this.ebookType === 'comic') return 'readers-comic-reader'
      else if (this.ebookType === 'pdf') return 'readers-pdf-reader'
      return null
    },
    ebookFile() {
      if (!this.media) return null
      // ebook file id is passed when reading a supplementary ebook
      if (this.ebookFileId) {
        return this.selectedLibraryItem.libraryFiles.find((lf) => lf.ino === this.ebookFileId)
      }
      return this.media.ebookFile
    },
    ebookFormat() {
      if (!this.ebookFile) return null
      // Use file extension for supplementary ebook
      if (!this.ebookFile.ebookFormat) {
        return this.ebookFile.metadata.ext.toLowerCase().slice(1)
      }
      return this.ebookFile.ebookFormat
    },
    ebookType() {
      if (this.isMobi) return 'mobi'
      else if (this.isEpub) return 'epub'
      else if (this.isPdf) return 'pdf'
      else if (this.isComic) return 'comic'
      return null
    },
    isEpub() {
      return this.ebookFormat == 'epub'
    },
    isMobi() {
      return this.ebookFormat == 'mobi' || this.ebookFormat == 'azw3'
    },
    isPdf() {
      return this.ebookFormat == 'pdf'
    },
    isComic() {
      return this.ebookFormat == 'cbz' || this.ebookFormat == 'cbr'
    },
    isLocal() {
      return !!this.ebookFile?.isLocal || !!this.ebookFile?.localFileId
    },
    localContentUrl() {
      return this.ebookFile?.contentUrl
    },
    ebookUrl() {
      if (!this.ebookFile) return null
      if (this.localContentUrl) {
        return Capacitor.convertFileSrc(this.localContentUrl)
      }

      if (this.ebookFileId) {
        return `/api/items/${this.selectedLibraryItem.id}/ebook/${this.ebookFileId}`
      }
      return `/api/items/${this.selectedLibraryItem.id}/ebook`
    },
    isPlayerOpen() {
      return this.$store.getters['getIsPlayerOpen']
    },
    isThisBookInPlayer() {
      const session = this.$store.state.currentPlaybackSession
      if (!session || !this.selectedLibraryItem) return false
      const ids = [this.lecternItemId, this.selectedLibraryItem.id, this.selectedLibraryItem.localLibraryItem?.id].filter(Boolean)
      return ids.includes(session.libraryItemId) || ids.includes(session.localLibraryItem?.id) || ids.includes(session.localLibraryItem?.libraryItemId)
    },
    canSwitchToAudio() {
      if (!this.selectedLibraryItem || this.selectedLibraryItem.mediaType === 'podcast') return false
      if (this.isThisBookInPlayer) return true
      const m = this.media || {}
      const numAudio = m.tracks?.length || m.numTracks || m.audioFiles?.length || 0
      if (numAudio > 0) return true
      const localM = this.selectedLibraryItem.localLibraryItem?.media || {}
      return (localM.tracks?.length || localM.numTracks || localM.audioFiles?.length || 0) > 0
    },
    /** The epub reader keeps the audio player out of sight until its menu is open. */
    hidesPlayer() {
      if (!this.show || !this.isEpub) return false
      if (this.showReadAlongBar) return true
      if (!this.showingToolbar) return true
      if (this.canSwitchToAudio && !this.isThisBookInPlayer) return true
      return false
    },
    keepProgress() {
      return this.$store.state.ereaderKeepProgress
    },
    readAlong() {
      return this.isEpub && (this.$store.state.ereaderReadAlong || isReadAlongFile(this.ebookFile))
    },
    /** Read-alongs have their own bar instead of the audio player. */
    showReadAlongBar() {
      return this.readAlong && this.readAlongPageTime !== null
    },
    /** The audio time of what is on screen. A loaded player moves along with the pages, so then it is the player's. */
    readAlongTime() {
      return this.isThisBookInPlayer && this.readAlongAudioTime !== null ? this.readAlongAudioTime : this.readAlongPageTime
    },
    audioSession() {
      return this.isThisBookInPlayer ? this.$store.state.currentPlaybackSession : null
    },
    audioDuration() {
      return Number(this.audioSession?.duration || this.media?.duration || this.selectedLibraryItem?.localLibraryItem?.media?.duration) || 0
    },
    audioChapters() {
      return this.audioSession?.chapters || this.media?.chapters || []
    },
    readAlongStartAudio() {
      return this.readAlong && this.$store.state.ereaderStartAudio
    },
    ebookFileId() {
      return this.$store.state.ereaderFileId
    },
    lecternItemId() {
      if (!this.selectedLibraryItem) return null
      if (!this.isLocal) return this.selectedLibraryItem.id
      if (this.selectedLibraryItem.serverAddress === this.$store.getters['user/getServerAddress']) {
        return this.selectedLibraryItem.libraryItemId || null
      }
      return null
    },
    canShowLectern() {
      return this.isEpub && this.hasLecternWorker && !!this.lecternItemId
    }
  },
  methods: {
    settingsUpdated() {
      this.$refs.readerComponent?.updateSettings?.(this.ereaderSettings)
      localStorage.setItem('ereaderSettings', JSON.stringify(this.ereaderSettings))

      this.initWatchVolume()
      this.initKeepScreenAwake()
    },
    goToChapter(href) {
      this.showTOCModal = false
      this.$refs.readerComponent?.goToChapter(href)
    },
    readerMounted() {
      if (this.isEpub) {
        this.loadEreaderSettings()
      }
    },
    readerLoaded(data) {
      if (this.isComic) {
        this.comicHasMetadata = data.hasMetadata
      }
    },
    clickMetadataBtn() {
      this.$refs.readerComponent?.clickShowInfoMenu()
    },
    clickTOCBtn() {
      this.hideToolbar()
      if (this.isComic) {
        this.$refs.readerComponent?.clickShowPageMenu?.()
      } else {
        this.chapters = this.$refs.readerComponent?.chapters || []
        this.showTOCModal = true
      }
    },
    startAudioFromReader() {
      if (this.readAlong && this.$refs.readerComponent?.readAlongItems?.length && this.$refs.readerComponent?.readAlongListenFromHere) {
        this.$refs.readerComponent.readAlongListenFromHere()
        return
      }
      if (!this.selectedLibraryItem) return
      const libraryItemId = this.isLocal ? this.selectedLibraryItem.id : this.selectedLibraryItem.localLibraryItem?.id || this.selectedLibraryItem.id
      this.$store.commit('setPlayerIsStartingPlayback', libraryItemId)
      this.$eventBus.$emit('play-item', { libraryItemId, serverLibraryItemId: this.lecternItemId })
    },
    clickListenFromReader() {
      this.hideToolbar()
      this.startAudioFromReader()
    },
    switchToCoverView() {
      this.hideToolbar()
      if (this.isThisBookInPlayer) {
        this.$eventBus.$emit('expand-player')
      } else {
        this.$eventBus.$emit('expand-player-on-start')
        this.startAudioFromReader()
      }
    },
    setReadAlongFullScreen(val) {
      this.readAlongFullScreen = val
      localStorage.setItem(FULL_SCREEN_KEY, val ? '1' : '0')
    },
    async clickReadAlongPlayPause() {
      await this.$hapticsImpact()
      if (this.$store.state.playerIsStartingPlayback) return
      if (this.isThisBookInPlayer && this.$store.state.playerIsPlaying) AbsAudioPlayer.pausePlayer()
      else this.startAudioFromReader()
    },
    async clickReadAlongJump(seconds) {
      await this.$hapticsImpact()
      const time = Math.max(0, (this.readAlongTime || 0) + seconds)
      this.$refs.readerComponent?.readAlongGoToTime?.(this.audioDuration ? Math.min(time, this.audioDuration) : time)
    },
    clickReadAlongReturn() {
      if (!this.showReadAlongBar) this.hideToolbar()
      this.$refs.readerComponent?.readAlongReturn?.()
    },
    clickSettingsBtn() {
      this.hideToolbar()
      this.showSettingsModal = true
    },
    async initLecternForBook() {
      this.hasLecternWorker = Boolean(await this.$readAlong.getWorkerUrl())
      if (!this.hasLecternWorker || !this.isEpub || !this.lecternItemId) return

      const progress = this.$store.getters['user/getUserMediaProgress'](this.lecternItemId)
      const lastUpdate = Number(progress?.lastUpdate) || 0
      const frac = Number(progress?.ebookProgress || progress?.progress) || 0
      this.lecternLastReadAt = lastUpdate || null
      this.lecternProgress = frac || null

      const status = await this.$readAlong.getAiStatus()
      this.aiAskEnabled = Boolean(status?.features?.ask)
      // Silently load already-cached X-Ray entries (0 LLM tokens) for long-press lookup
      if (status?.features?.xray) {
        const pos = { fraction: frac || 0 }
        if (progress?.ebookLocation && String(progress.ebookLocation).startsWith('epubcfi')) pos.cfi = progress.ebookLocation
        if (Number(progress?.currentTime) > 0) pos.time = Number(progress.currentTime)
        this.$readAlong
          .xray(this.lecternItemId, { pos, cachedOnly: true })
          .then((res) => {
            if (res?.status === 'ready') this.onXrayLoaded(res)
          })
          .catch(() => {})
      }

      const minDays = status?.recapAfterDays ?? 3
      if (!status?.features?.recap || minDays <= 0 || !lastUpdate || frac < 0.01 || frac > 0.99) return

      const daysAgo = Math.floor((Date.now() - lastUpdate) / 86_400_000)
      if (daysAgo < minDays) return

      const promptKey = `lecternRecapPrompted-${this.lecternItemId}`
      const today = new Date().toISOString().slice(0, 10)
      if (localStorage.getItem(promptKey) === today) return

      this.recapBannerDays = daysAgo
      this.showRecapBanner = true
    },
    onXrayLoaded(res) {
      this.xrayEntries = [...(res?.people || []), ...(res?.places || []), ...(res?.terms || [])]
    },
    async clickLecternBtn() {
      this.hideToolbar()
      this.showRecapBanner = false
      this.lecternInitialTab = 'recap'
      this.lecternFocusEntityId = null
      this.lecternAskContext = null
      this.lecternPosition = (await this.$refs.readerComponent?.getCurrentPosition?.()) || { fraction: this.lecternProgress || 0 }
      this.showLecternModal = true
    },
    async openXrayEntity(entity) {
      this.hideToolbar()
      this.showRecapBanner = false
      this.lecternInitialTab = 'xray'
      this.lecternFocusEntityId = entity?.id || null
      this.lecternAskContext = null
      this.lecternPosition = (await this.$refs.readerComponent?.getCurrentPosition?.()) || { fraction: this.lecternProgress || 0 }
      this.showLecternModal = true
    },
    async openAskSelection(askContext) {
      this.hideToolbar()
      this.showRecapBanner = false
      this.lecternInitialTab = 'ask'
      this.lecternFocusEntityId = null
      this.lecternAskContext = askContext
      this.lecternPosition = (await this.$refs.readerComponent?.getCurrentPosition?.()) || { fraction: this.lecternProgress || 0 }
      this.showLecternModal = true
    },
    openRecapFromBanner() {
      this.dismissRecapBanner()
      this.clickLecternBtn()
    },
    dismissRecapBanner() {
      this.showRecapBanner = false
      if (this.lecternItemId) {
        localStorage.setItem(`lecternRecapPrompted-${this.lecternItemId}`, new Date().toISOString().slice(0, 10))
      }
    },
    /** The open menu covers part of an epub page, so pages don't turn behind it. */
    closeMenuInstead() {
      if (!this.isEpub || !this.showingToolbar) return false
      this.hideToolbar()
      return true
    },
    next() {
      if (this.closeMenuInstead()) return
      if (this.$refs.readerComponent && this.$refs.readerComponent.next) {
        this.$refs.readerComponent.next()
      }
    },
    prev() {
      if (this.closeMenuInstead()) return
      if (this.$refs.readerComponent && this.$refs.readerComponent.prev) {
        this.$refs.readerComponent.prev()
      }
    },
    /** One touch is a tap, a sideways swipe (epubjs turns the page, unless the menu is open) or a vertical swipe (the menu), never two of them. */
    epubGesture() {
      const touchTimeMs = Date.now() - this.touchstartTime
      const dx = this.touchendX - this.touchstartX
      const dy = this.touchendY - this.touchstartY
      const axis = gestureAxis(dx, dy)
      if (!axis) {
        if (this.showSettingsModal) this.showSettingsModal = false
        else this.epubTap(touchTimeMs)
      } else if (this.touchstartPoint && isInBottomZone(this.touchstartPoint)) {
        // from the bottom, any upward swipe opens the menu, also a slanted one
        if (dy <= -SWIPE_DISTANCE / 2) this.openMenuFromPage()
        else if (dy >= SWIPE_DISTANCE) this.hideToolbar()
      } else if (axis === 'y') {
        if (Math.abs(dy) < SWIPE_DISTANCE || touchTimeMs >= 1000) return
        if (dy < 0) this.openMenuFromPage()
        else this.hideToolbar()
      } else {
        this.hideToolbar()
      }
    },
    handleGesture() {
      if (this.isEpub) {
        this.epubGesture()
        return
      }
      // Swipes must be less than 1s. Must be > 60px drag and X distance > Y distance
      const touchTimeMs = Date.now() - this.touchstartTime

      const touchDistanceX = Math.abs(this.touchendX - this.touchstartX)
      const touchDistanceY = Math.abs(this.touchendY - this.touchstartY)
      const touchDistance = Math.sqrt(Math.pow(this.touchstartX - this.touchendX, 2) + Math.pow(this.touchstartY - this.touchendY, 2))
      if (touchDistance < 30) {
        if (this.showSettingsModal) {
          this.showSettingsModal = false
        } else if (touchTimeMs < 1000) {
          this.toggleToolbar()
        }
        return
      }
      if (touchTimeMs >= 1000) {
        return
      }

      if (touchDistanceX < 60 || touchDistanceY > touchDistanceX) {
        return
      }
      this.hideToolbar()
      if (this.touchendX < this.touchstartX) {
        this.next()
      }
      if (this.touchendX > this.touchstartX) {
        this.prev()
      }
    },
    /**
     * Epub taps work like KOReader: the top strip and the bottom quarter open
     * the menu (with the audio player), the left third goes back a page and the rest
     * goes forward. Any tap closes an open menu or selection popup. A long
     * press opens the selection popup (Play from here, Copy, Highlight), but
     * not in the bottom quarter: that only opens the menu.
     */
    epubTap(touchTimeMs) {
      if (this.$refs.readerComponent?.hasActiveSelection?.()) {
        this.$refs.readerComponent.clearSelection()
        return
      }
      if (!this.showingToolbar && this.touchstartPoint && isInBottomZone(this.touchstartPoint)) {
        this.openMenuFromPage()
        return
      }
      if (touchTimeMs >= LONG_PRESS_MS) {
        this.$refs.readerComponent?.openSelectionAt?.(this.touchendTarget, this.touchendClientPoint)
        return
      }
      if (this.showingToolbar) {
        this.hideToolbar()
        return
      }
      const { x, y } = this.touchendPoint || { x: window.innerWidth, y: window.innerHeight / 2 }
      if (y < window.innerHeight * MENU_ZONE_TOP) {
        this.openMenuFromPage()
      } else if (x < window.innerWidth * PREV_ZONE_WIDTH) {
        this.prev()
      } else {
        this.next()
      }
    },
    /** The menu appears under the finger: the click that follows the touch must not press it. */
    openMenuFromPage() {
      this.ignoreClicksUntil = Date.now() + GHOST_CLICK_MS
      this.showToolbar()
    },
    blockGhostClick(e) {
      if (Date.now() > this.ignoreClicksUntil) return
      e.preventDefault()
      e.stopPropagation()
    },
    /** Touches on the audio player (shown with the menu) are the player's. */
    isPlayerTouch(e) {
      const target = e.changedTouches?.[0]?.target || e.target
      return !!target?.closest?.('#streamContainer')
    },
    showToolbar() {
      this.$refs.readerComponent?.clearSelection?.()
      if (this.showReadAlongBar && this.readAlongFullScreen) this.setReadAlongFullScreen(false)
      this.showingToolbar = true
      this.$showHideStatusBar(true)
    },
    hideToolbar() {
      this.showingToolbar = false
      this.$showHideStatusBar(false)
    },
    toggleToolbar() {
      if (this.showingToolbar) this.hideToolbar()
      else this.showToolbar()
    },
    cancelLongPress() {
      if (this.longPressTimer) {
        clearTimeout(this.longPressTimer)
        this.longPressTimer = null
      }
    },
    touchstart(e) {
      if (this.isPlayerTouch(e)) return
      // Ignore rapid touch, together with its touchend. Epub pages may be flipped faster.
      if (this.touchstartTime && Date.now() - this.touchstartTime < (this.isEpub ? 50 : 250)) {
        this.touchIdentifier = null
        return
      }

      this.cancelLongPress()
      this.longPressFired = false

      const touch = e.touches[0]
      this.touchstartX = touch.screenX
      this.touchstartY = touch.screenY
      this.touchstartTime = Date.now()
      this.touchIdentifier = touch.identifier
      this.touchstartTarget = touch.target || e.target
      this.touchstartClientPoint = { x: touch.clientX, y: touch.clientY }
      this.touchstartPoint = viewportPoint(touch)

      if (this.isEpub && !this.showingToolbar && !this.showSettingsModal && !this.showTOCModal && !isInBottomZone(this.touchstartPoint)) {
        const target = this.touchstartTarget
        const clientPoint = this.touchstartClientPoint
        this.longPressTimer = setTimeout(() => {
          this.longPressTimer = null
          const opened = this.$refs.readerComponent?.openSelectionAt?.(target, clientPoint)
          if (opened) {
            this.longPressFired = true
            Haptics.impact({ style: ImpactStyle.Light }).catch(() => {})
          }
        }, LONG_PRESS_MS)
      }
    },
    touchmove(e) {
      if (!this.longPressTimer) return
      const touch = Array.from(e.touches || []).find((t) => t.identifier === this.touchIdentifier)
      if (!touch) return
      const dx = touch.screenX - this.touchstartX
      const dy = touch.screenY - this.touchstartY
      if (dx * dx + dy * dy > 400) {
        this.cancelLongPress()
      }
    },
    touchcancel() {
      this.cancelLongPress()
      this.longPressFired = false
    },
    touchend(e) {
      if (this.isPlayerTouch(e) || this.touchIdentifier !== e.changedTouches[0].identifier) {
        return
      }

      this.cancelLongPress()
      if (this.longPressFired) {
        this.longPressFired = false
        return
      }

      const touch = e.changedTouches[0]
      this.touchendX = touch.screenX
      this.touchendY = touch.screenY
      this.touchendTarget = touch.target || e.target
      this.touchendPoint = viewportPoint(touch)
      this.touchendClientPoint = { x: touch.clientX, y: touch.clientY }
      this.handleGesture()
    },
    closeEvt() {
      this.show = false
    },
    loadEreaderSettings() {
      try {
        const settings = localStorage.getItem('ereaderSettings')
        if (settings) {
          const _ereaderSettings = JSON.parse(settings)
          for (const key in this.ereaderSettings) {
            if (_ereaderSettings[key] !== undefined) {
              this.ereaderSettings[key] = _ereaderSettings[key]
            }
          }
          this.settingsUpdated()
        }
      } catch (error) {
        console.error('Failed to load ereader settings', error)
      }
    },
    async initWatchVolume() {
      if (this.isInittingWatchVolume || !this.isEpub) return
      this.isInittingWatchVolume = true
      const isWatching = await VolumeButtons.isWatching()

      if (this.ereaderSettings.navigateWithVolume !== 'none' && (this.ereaderSettings.navigateWithVolumeWhilePlaying || !this.isPlayerOpen)) {
        if (!isWatching.value) {
          const options = {
            disableSystemVolumeHandler: true,
            suppressVolumeIndicator: true
          }
          await VolumeButtons.watchVolume(options, this.volumePressed)
        }
      } else if (isWatching.value) {
        await VolumeButtons.clearWatch().catch((error) => {
          console.error('Failed to clear volume watch', error)
        })
      }

      this.isInittingWatchVolume = false
    },
    async initKeepScreenAwake() {
      try {
        if (this.ereaderSettings.keepScreenAwake) {
          await KeepAwake.keepAwake()
          console.log('Reader keep screen awake enabled')
        } else {
          await KeepAwake.allowSleep()
          console.log('Reader keep screen awake disabled')
        }
      } catch (error) {
        console.error('Failed to init keep screen awake', error)
      }
    },
    registerListeners() {
      this.$eventBus.$on('close-ebook', this.closeEvt)
      document.body.addEventListener('touchstart', this.touchstart)
      document.body.addEventListener('touchmove', this.touchmove)
      document.body.addEventListener('touchcancel', this.touchcancel)
      document.body.addEventListener('touchend', this.touchend)
      GHOST_EVENTS.forEach((type) => window.addEventListener(type, this.blockGhostClick, true))
      this.initWatchVolume()
      this.initKeepScreenAwake()
    },
    unregisterListeners() {
      this.cancelLongPress()
      this.$eventBus.$off('close-ebook', this.closeEvt)
      document.body.removeEventListener('touchstart', this.touchstart)
      document.body.removeEventListener('touchmove', this.touchmove)
      document.body.removeEventListener('touchcancel', this.touchcancel)
      document.body.removeEventListener('touchend', this.touchend)
      GHOST_EVENTS.forEach((type) => window.removeEventListener(type, this.blockGhostClick, true))
      VolumeButtons.clearWatch().catch((error) => {
        console.error('Failed to clear volume watch', error)
      })
      KeepAwake.allowSleep().catch((error) => {
        console.error('Failed to allow sleep', error)
      })
    },
    volumePressed(e) {
      if (this.ereaderSettings.navigateWithVolume == 'enabled') {
        if (e.direction == 'up') {
          this.prev()
        } else {
          this.next()
        }
      } else if (this.ereaderSettings.navigateWithVolume == 'mirrored') {
        if (e.direction == 'down') {
          this.prev()
        } else {
          this.next()
        }
      }
    }
  },
  beforeDestroy() {
    this.$store.commit('setReaderHidesPlayer', false)
    this.unregisterListeners()
  }
}
</script>
