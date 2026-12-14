<template>
  <div
    v-if="visible"
    class="fixed left-3 right-3 z-40 pointer-events-auto rounded-xl border px-3.5 py-2.5 shadow-lg flex items-center gap-3"
    :class="isLight ? 'bg-white/95 text-black border-gray-300' : 'bg-[#2a2a2a]/95 text-white border-white/15'"
    :style="{ top: topOffset }"
    @touchstart.stop
    @touchend.stop
    @click.stop
  >
    <span class="material-symbols text-xl text-amber-400 flex-none">auto_awesome</span>
    <div class="flex-1 min-w-0">
      <p class="text-xs font-semibold truncate">Welcome back</p>
      <p class="text-[11px] opacity-75 truncate">Last read {{ daysAgo }} days ago · Catch up without spoilers?</p>
    </div>
    <button
      type="button"
      class="px-3 py-1.5 rounded-lg text-xs font-semibold whitespace-nowrap"
      :class="isLight ? 'bg-amber-100 text-amber-900' : 'bg-amber-500/25 text-amber-300'"
      @click="$emit('open')"
    >
      Recap
    </button>
    <button type="button" class="p-1 opacity-60" @click="$emit('dismiss')">
      <span class="material-symbols text-lg leading-none">close</span>
    </button>
  </div>
</template>

<script>
export default {
  props: {
    visible: Boolean,
    daysAgo: {
      type: Number,
      default: 0
    },
    theme: String,
    topOffset: {
      type: String,
      default: '3.25rem'
    }
  },
  computed: {
    isLight() {
      return this.theme === 'light'
    }
  }
}
</script>
