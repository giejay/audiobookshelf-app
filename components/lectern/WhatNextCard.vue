<template>
  <div v-if="visible" class="px-4 pt-3 pb-1">
    <div class="rounded-xl border border-fg/10 bg-bg/80 p-3.5 shadow-sm space-y-2.5" @click="openPage()">
      <div class="flex items-center justify-between gap-2">
        <div class="flex items-center gap-2">
          <span class="material-symbols text-xl text-amber-400">auto_awesome</span>
          <span class="text-sm font-semibold">What next?</span>
        </div>
        <span class="material-symbols text-lg text-fg-muted">chevron_right</span>
      </div>

      <div class="rounded-lg border border-fg/15 bg-fg/5 px-3 py-2 text-xs text-fg-muted">
        Describe what you're in the mood for…
      </div>

      <div class="flex items-center gap-1.5 flex-wrap">
        <button
          type="button"
          class="px-2.5 py-1 rounded-full text-[11px] border border-fg/15 bg-fg/5 text-fg-muted"
          @click.stop="openPage('series')"
        >
          Next in a series
        </button>
        <button
          type="button"
          class="px-2.5 py-1 rounded-full text-[11px] border border-fg/15 bg-fg/5 text-fg-muted"
          @click.stop="openPage('like_last')"
        >
          Like my last book
        </button>
        <button
          type="button"
          class="px-2.5 py-1 rounded-full text-[11px] border border-fg/15 bg-fg/5 text-fg-muted"
          @click.stop="openPage('short')"
        >
          Short (&lt; 8h)
        </button>
      </div>
    </div>
  </div>
</template>

<script>
export default {
  props: {
    isPodcastLibrary: Boolean
  },
  data() {
    return {
      visible: false
    }
  },
  watch: {
    isPodcastLibrary() {
      this.checkVisible()
    },
    '$store.state.user.user'() {
      this.checkVisible()
    }
  },
  methods: {
    async checkVisible() {
      if (this.isPodcastLibrary || !this.$store.state.user.user) {
        this.visible = false
        return
      }
      const worker = await this.$readAlong.getWorkerUrl()
      if (!worker) {
        this.visible = false
        return
      }
      const status = await this.$readAlong.getAiStatus()
      // Show when recommend feature is on (or worker exists so series-next still works)
      this.visible = Boolean(status?.features?.recommend)
    },
    openPage(chip) {
      const query = chip ? { chip } : {}
      this.$router.push({ path: '/what-next', query })
    }
  },
  mounted() {
    this.checkVisible()
  }
}
</script>
