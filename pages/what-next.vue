<template>
  <div class="w-full h-full overflow-y-auto px-4 py-4 pb-24">
    <div class="flex items-center gap-2 mb-4">
      <button type="button" class="p-1 -ml-1 text-fg-muted" @click="$router.back()">
        <span class="material-symbols text-2xl">arrow_back</span>
      </button>
      <span class="material-symbols text-2xl text-amber-400">auto_awesome</span>
      <h1 class="text-lg font-semibold">What next?</h1>
    </div>

    <!-- Prompt bar -->
    <form class="flex items-center gap-2 mb-3" @submit.prevent="runSearch">
      <input
        v-model="prompt"
        type="text"
        placeholder="short, adventurous, not too dark…"
        class="flex-1 rounded-xl border border-fg/15 bg-fg/5 px-3.5 py-2.5 text-sm text-fg placeholder:text-fg-muted focus:outline-none focus:border-amber-400/60"
      />
      <button
        type="submit"
        :disabled="loading"
        class="px-4 py-2.5 rounded-xl text-sm font-semibold bg-amber-500/25 text-amber-300 border border-amber-400/40 disabled:opacity-50"
      >
        Go
      </button>
    </form>

    <!-- Quick chips -->
    <div class="flex items-center gap-1.5 flex-wrap mb-4">
      <button
        v-for="chip in chipOptions"
        :key="chip.id"
        type="button"
        class="px-3 py-1.5 rounded-full text-xs border transition-colors"
        :class="selectedChips.includes(chip.id) ? 'bg-amber-500/20 text-amber-300 border-amber-400/50 font-medium' : 'border-fg/15 bg-fg/5 text-fg-muted'"
        @click="toggleChip(chip.id)"
      >
        {{ chip.label }}
      </button>
    </div>

    <!-- Loading -->
    <div v-if="loading" class="py-12 flex flex-col items-center justify-center gap-3 text-fg-muted">
      <widgets-spinner-icon class="h-7 w-7" />
      <p class="text-sm">Searching your library…</p>
    </div>

    <!-- Error -->
    <div v-else-if="error" class="rounded-xl border border-error/30 bg-error/10 p-4 space-y-3">
      <p class="text-sm text-error">{{ error }}</p>
      <button type="button" class="px-3 py-1.5 rounded-lg text-xs font-medium border border-fg/20" @click="runSearch">Try again</button>
    </div>

    <!-- Results -->
    <div v-else-if="items.length" class="space-y-3">
      <div
        v-for="item in items"
        :key="item.itemId"
        class="rounded-xl border border-fg/10 bg-fg/5 p-3 flex items-start gap-3 active:bg-fg/10 cursor-pointer"
        @click="openItem(item.itemId)"
      >
        <img
          :src="coverSrc(item.itemId)"
          alt=""
          loading="lazy"
          class="w-12 rounded object-cover flex-none bg-fg/10"
          style="height: 4.5rem"
        />
        <div class="flex-1 min-w-0 space-y-1">
          <p class="text-sm font-semibold leading-snug line-clamp-2">{{ item.title }}</p>
          <p class="text-xs text-fg-muted truncate">
            <span>{{ item.author }}</span>
            <span v-if="item.duration"> · {{ formatDuration(item.duration) }}</span>
          </p>
          <p class="text-xs leading-relaxed opacity-90">{{ item.reason }}</p>
        </div>
      </div>

      <p class="text-xs text-fg-muted text-center pt-2">
        <span v-if="!usedAi">Next in your series (no AI used)</span>
        <span v-else>Picked from {{ totalCandidates }} matching books in your library</span>
      </p>
    </div>

    <!-- Empty state after search -->
    <div v-else-if="searched" class="py-12 text-center text-sm text-fg-muted">
      No matching books found in your library. Try removing a filter or broadening your prompt.
    </div>

    <!-- Initial hint -->
    <div v-else class="py-10 text-center space-y-2 text-fg-muted">
      <span class="material-symbols text-4xl block opacity-60">menu_book</span>
      <p class="text-sm">Tell Lectern what you feel like reading, or tap a chip above.</p>
    </div>
  </div>
</template>

<script>
export default {
  data() {
    return {
      prompt: '',
      selectedChips: ['unread'],
      items: [],
      totalCandidates: 0,
      usedAi: false,
      loading: false,
      searched: false,
      error: null,
      requestSeq: 0
    }
  },
  computed: {
    chipOptions() {
      return [
        { id: 'like_last', label: 'Like my last book' },
        { id: 'series', label: 'Next in a series' },
        { id: 'unread', label: 'Unread only' },
        { id: 'short', label: 'Short (< 8h)' }
      ]
    },
    currentBookLibraryId() {
      const mediaType = this.$store.getters['libraries/getCurrentLibraryMediaType']
      if (mediaType !== 'book') return null
      return this.$store.state.libraries.currentLibraryId || null
    }
  },
  methods: {
    toggleChip(id) {
      const idx = this.selectedChips.indexOf(id)
      if (idx >= 0) this.selectedChips.splice(idx, 1)
      else this.selectedChips.push(id)
      // Immediately refresh when toggling a quick chip (like Next in a series)
      this.runSearch()
    },
    coverSrc(itemId) {
      return this.$store.getters['globals/getLibraryItemCoverSrcById'](itemId)
    },
    formatDuration(seconds) {
      const mins = Math.max(1, Math.round(seconds / 60))
      if (mins < 60) return `${mins}m`
      const h = Math.floor(mins / 60)
      const m = mins % 60
      return m ? `${h}h ${m}m` : `${h}h`
    },
    openItem(itemId) {
      this.$router.push(`/item/${itemId}`)
    },
    async runSearch() {
      const seq = ++this.requestSeq
      this.loading = true
      this.error = null
      try {
        const chips = [...this.selectedChips]
        if (!chips.includes('unread')) chips.push('include_read')
        const lang = this.$languageCodes?.current || document.documentElement.lang || navigator.language || 'en'
        const res = await this.$readAlong.recommend({
          prompt: this.prompt,
          chips,
          limit: 6,
          libraryId: this.currentBookLibraryId,
          lang
        })
        if (seq !== this.requestSeq) return
        this.items = res?.items || []
        this.totalCandidates = res?.totalCandidates || 0
        this.usedAi = Boolean(res?.usedAi)
        this.searched = true
      } catch (err) {
        if (seq !== this.requestSeq) return
        this.error = err?.message || 'Could not get recommendations'
      } finally {
        if (seq === this.requestSeq) this.loading = false
      }
    }
  },
  mounted() {
    const chip = this.$route.query?.chip
    if (chip && typeof chip === 'string') {
      if (!this.selectedChips.includes(chip)) this.selectedChips.push(chip)
      this.runSearch()
    }
  }
}
</script>
