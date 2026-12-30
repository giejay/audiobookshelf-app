<template>
  <!-- full screen text: one line of times, tap or swipe up to get the bar back -->
  <button
    v-if="fullScreen"
    type="button"
    aria-label="Show the player bar"
    class="fixed bottom-0 left-0 right-0 z-30 h-14 px-4 pb-2 flex items-end justify-between gap-3 text-xs opacity-60 tabular-nums"
    @touchstart.stop="touchstart"
    @touchend.stop="touchend"
    @click.stop="$emit('update:fullScreen', false)"
  >
    <span>{{ timeLabel }}</span>
    <span class="truncate">{{ statusLabel }}</span>
    <span>{{ progressLabel }}</span>
  </button>

  <div
    v-else
    class="fixed bottom-0 left-0 right-0 z-30 bg-bg text-fg"
    style="box-shadow: 0px -4px 10px #11111155"
    @touchstart.stop="touchstart"
    @touchend.stop="touchend"
    @mousedown.stop
    @mouseup.stop
    @click.stop
  >
    <!-- more controls, shown together with the menu at the top -->
    <div v-if="expanded" class="px-5 pt-2">
      <div class="relative h-9 flex items-center" @touchstart.stop @touchend.stop>
        <div class="relative w-full h-1.5 rounded-full bg-fg/20">
          <div class="absolute left-0 top-0 h-full rounded-full bg-fg" :style="{ width: percent(shownTime) }" />
          <div v-if="returnTime !== null" class="absolute w-1 h-4 -top-[5px] rounded-sm bg-amber-400" :style="{ left: percent(returnTime) }" />
        </div>
        <input type="range" aria-label="Position in the book" class="absolute inset-0 w-full h-full m-0 opacity-0" min="0" :max="Math.floor(duration)" step="1" :value="Math.floor(shownTime)" @input="scrubbing" @change="scrubbed" />
      </div>
      <div class="flex items-center justify-between text-xs text-fg-muted tabular-nums">
        <button type="button" aria-label="Jump back" :class="{ invisible: !canJump }" class="h-11 w-11 flex items-center justify-start text-fg" @click="$emit('jump', -jumpBackwardsTime)">
          <span class="material-symbols text-2xl">replay</span>
        </button>
        <span class="truncate px-2">{{ chapterLabel }}</span>
        <span>-{{ $secondsToTimestamp(Math.max(0, duration - shownTime)) }}</span>
        <button type="button" aria-label="Jump forward" :class="{ invisible: !canJump }" class="h-11 w-11 flex items-center justify-end text-fg" @click="$emit('jump', jumpForwardTime)">
          <span class="material-symbols text-2xl">forward_media</span>
        </button>
      </div>
    </div>

    <div class="h-[72px] flex items-center" :class="expanded ? 'pl-5 pr-3' : 'px-1'">
      <!-- no page buttons while the menu covers part of the page -->
      <button v-if="!expanded" type="button" aria-label="Previous page" class="h-14 w-12 flex-none flex items-center justify-center" @click="$emit('prev')">
        <span class="material-symbols text-3xl">chevron_left</span>
      </button>
      <button type="button" :aria-label="playing ? 'Pause' : 'Play from this page'" class="h-12 w-12 flex-none rounded-full bg-fg text-bg flex items-center justify-center" @click="$emit('play-pause')">
        <widgets-spinner-icon v-if="loading" class="h-6 w-6" />
        <span v-else class="material-symbols fill text-3xl">{{ playing ? 'pause' : 'play_arrow' }}</span>
      </button>

      <button type="button" :aria-label="expanded ? 'Hide menu' : 'Show menu'" class="h-14 flex-1 min-w-0 px-3 flex flex-col justify-center text-left" @click="toggleMenu">
        <span class="text-lg leading-tight font-medium tabular-nums">{{ timeLabel }}</span>
        <span class="text-xs leading-tight text-fg-muted truncate w-full">{{ statusLabel }}</span>
      </button>

      <button v-if="returnTime !== null" type="button" :aria-label="`Back to ${$secondsToTimestamp(returnTime)}`" class="h-10 px-2.5 flex-none rounded-full bg-amber-400 text-black text-xs font-semibold tabular-nums flex items-center gap-1" @click="$emit('return')">
        <span class="material-symbols text-base leading-none">undo</span>
        {{ $secondsToTimestamp(returnTime) }}
      </button>
      <button v-if="expanded" type="button" aria-label="Hide menu" class="h-14 w-11 flex-none flex items-center justify-center" @click="toggleMenu">
        <span class="material-symbols text-2xl">keyboard_arrow_down</span>
      </button>
      <button v-else type="button" aria-label="Full screen text" class="h-14 w-11 flex-none flex items-center justify-center" @click="$emit('update:fullScreen', true)">
        <span class="material-symbols text-2xl">fullscreen</span>
      </button>
      <button v-if="!expanded" type="button" aria-label="Next page" class="h-14 w-12 flex-none flex items-center justify-center" @click="$emit('next')">
        <span class="material-symbols text-3xl">chevron_right</span>
      </button>
    </div>
  </div>
</template>

<script>
import { gestureAxis, SWIPE_DISTANCE } from '@/utils/readerGestures'

/**
 * Controls under the text of a read-along: turn pages, play, and where the page
 * is on the audio timeline. It fits in the room the epub reader keeps free
 * below the text, so showing or hiding it does not change the pages.
 */
export default {
  props: {
    // audio time (seconds) of what is on screen
    time: {
      type: Number,
      default: null
    },
    duration: {
      type: Number,
      default: 0
    },
    // where the audio was before paging, or null
    returnTime: {
      type: Number,
      default: null
    },
    chapters: {
      type: Array,
      default: () => []
    },
    playing: Boolean,
    // the audio is loaded in the player
    canJump: Boolean,
    loading: Boolean,
    // the menu is open
    expanded: Boolean,
    fullScreen: Boolean
  },
  data() {
    return {
      scrubTime: null,
      isScrubbing: false,
      touch: null
    }
  },
  watch: {
    time() {
      if (!this.isScrubbing) this.scrubTime = null
    },
    expanded() {
      this.isScrubbing = false
      this.scrubTime = null
    }
  },
  computed: {
    shownTime() {
      return this.scrubTime ?? this.time ?? 0
    },
    timeLabel() {
      return this.time === null && this.scrubTime === null ? '--:--' : this.$secondsToTimestamp(this.shownTime)
    },
    progressLabel() {
      return this.duration ? `${Math.floor((this.shownTime / this.duration) * 100)}%` : ''
    },
    chapterLabel() {
      const chapter = this.chapters.find((c) => this.shownTime >= c.start && this.shownTime < c.end)
      if (!chapter) return ''
      return `${this.minutes(chapter.end - this.shownTime)} left in chapter`
    },
    /** While paging: how far the page is from the audio. Otherwise what is left of the chapter. */
    statusLabel() {
      if (this.playing || this.returnTime === null) return this.chapterLabel
      const away = this.shownTime - this.returnTime
      if (Math.abs(away) < 1) return 'At the audio'
      return `${this.minutes(Math.abs(away))} ${away < 0 ? 'before' : 'after'} the audio`
    },
    jumpForwardTime() {
      return this.$store.getters['getJumpForwardTime']
    },
    jumpBackwardsTime() {
      return this.$store.getters['getJumpBackwardsTime']
    }
  },
  methods: {
    minutes(seconds) {
      const minutes = Math.round(seconds / 60)
      return minutes < 1 ? '<1 min' : `${minutes} min`
    },
    percent(time) {
      return this.duration ? `${Math.min(100, Math.max(0, (time / this.duration) * 100))}%` : '0%'
    },
    scrubbing(e) {
      this.isScrubbing = true
      this.scrubTime = Number(e.target.value)
    },
    scrubbed(e) {
      this.isScrubbing = false
      this.scrubTime = Number(e.target.value)
      this.$emit('seek', this.scrubTime)
    },
    toggleMenu() {
      this.$emit(this.expanded ? 'close-menu' : 'open-menu')
    },
    touchstart(e) {
      const { screenX, screenY } = e.changedTouches[0]
      this.touch = { x: screenX, y: screenY }
    },
    /** Swipe up on the bar opens the menu, swipe down closes it. Sideways does nothing. */
    touchend(e) {
      if (!this.touch) return
      const { screenX, screenY } = e.changedTouches[0]
      const dx = screenX - this.touch.x
      const dy = screenY - this.touch.y
      this.touch = null
      if (gestureAxis(dx, dy) !== 'y' || Math.abs(dy) < SWIPE_DISTANCE / 2) return
      e.preventDefault() // no click on the button under the finger
      this.$emit(dy < 0 ? 'open-menu' : 'close-menu')
    }
  }
}
</script>
