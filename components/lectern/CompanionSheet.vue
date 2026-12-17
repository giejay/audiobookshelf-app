<template>
  <modals-fullscreen-modal v-model="show" :theme="resolvedTheme" threeQuartersScreen>
    <div class="flex flex-col h-full w-full" style="box-shadow: 0px -8px 16px #00000055">
      <!-- Header with tabs -->
      <div class="flex items-center justify-between px-4 pt-3 pb-2 border-b border-fg/10 flex-none">
        <div class="flex items-center gap-1.5">
          <button
            v-for="tab in tabs"
            :key="tab.id"
            type="button"
            class="px-3 py-1.5 rounded-full text-sm font-medium transition-colors"
            :class="activeTab === tab.id ? 'bg-amber-500/20 text-amber-400 border border-amber-400/40' : 'text-fg-muted'"
            @click="activeTab = tab.id"
          >
            {{ tab.label }}
          </button>
        </div>
        <button type="button" class="flex p-1 text-fg-muted" @click.stop="show = false">
          <span class="material-symbols text-2xl">close</span>
        </button>
      </div>

      <!-- Content area -->
      <div class="flex-1 min-h-0 flex flex-col px-4 py-3">
        <!-- Top-level loading while checking sidecar AI status -->
        <div v-if="statusLoading" class="py-10 flex flex-col items-center justify-center gap-3 text-fg-muted">
          <widgets-spinner-icon class="h-7 w-7" />
          <p class="text-sm">Connecting to Lectern…</p>
        </div>

        <!-- Top-level connection/config error (applies to every tab) -->
        <div v-else-if="statusError" class="rounded-xl border border-error/30 bg-error/10 p-4 space-y-3">
          <p class="text-sm text-error">{{ statusError }}</p>
          <button type="button" class="px-3 py-1.5 rounded-lg text-xs font-medium border border-fg/20" @click="openSheet">Try again</button>
        </div>

        <!-- AI off / unavailable state -->
        <div v-else-if="aiDisabledMessage" class="py-8 text-center">
          <span class="material-symbols text-4xl text-fg-muted mb-2 block">auto_awesome</span>
          <p class="text-sm text-fg-muted">{{ aiDisabledMessage }}</p>
        </div>

        <!-- RECAP TAB -->
        <div v-else-if="activeTab === 'recap'" class="flex-1 min-h-0 overflow-y-auto space-y-4 pb-6">
          <!-- Meta line -->
          <div v-if="metaLine" class="text-xs text-fg-muted flex items-center gap-1.5 flex-wrap">
            <span>{{ metaLine }}</span>
          </div>

          <!-- Preparing chapters state -->
          <div v-if="preparing" class="rounded-xl border border-fg/10 bg-fg/5 p-4 space-y-2.5">
            <div class="flex items-center gap-2.5">
              <widgets-spinner-icon class="h-5 w-5 flex-none" />
              <div class="min-w-0">
                <p class="text-sm font-medium">Preparing recap (first time for this book)</p>
                <p class="text-xs text-fg-muted truncate">
                  Chapter {{ preparing.done }} of {{ preparing.total }}
                </p>
              </div>
            </div>
            <div class="h-1.5 w-full rounded-full bg-fg/10 overflow-hidden">
              <div class="h-full bg-amber-400 transition-all duration-500" :style="{ width: prepPercent + '%' }" />
            </div>
          </div>

          <!-- Loading state -->
          <div v-else-if="loading" class="py-10 flex flex-col items-center justify-center gap-3 text-fg-muted">
            <widgets-spinner-icon class="h-7 w-7" />
            <p class="text-sm">Writing your spoiler-free recap…</p>
          </div>

          <!-- Error state -->
          <div v-else-if="error" class="rounded-xl border border-error/30 bg-error/10 p-4 space-y-3">
            <p class="text-sm text-error">{{ error }}</p>
            <button type="button" class="px-3 py-1.5 rounded-lg text-xs font-medium border border-fg/20" @click="aiStatus ? loadRecap() : openSheet()">Try again</button>
          </div>

          <!-- Ready state -->
          <template v-else-if="recap">
            <div v-if="!recap.spoilerSafe" class="rounded-lg border border-amber-500/40 bg-amber-500/10 px-3 py-2 text-xs text-amber-300 flex items-start gap-2">
              <span class="material-symbols text-base leading-tight flex-none">warning</span>
              <span>{{ recap.warning || 'Generated from model memory (no EPUB) — may contain spoilers or inaccuracies.' }}</span>
            </div>

            <div v-if="recap.previously" class="space-y-1.5">
              <h3 class="text-xs font-semibold uppercase tracking-wider text-fg-muted">Previously</h3>
              <p v-for="(para, i) in paragraphs(recap.previously)" :key="'p-' + i" class="text-sm leading-relaxed">
                {{ para }}
              </p>
            </div>

            <div v-if="recap.whereYouLeftOff" class="rounded-xl border border-fg/10 bg-fg/5 p-3.5 space-y-1.5">
              <h3 class="text-xs font-semibold uppercase tracking-wider text-amber-400">Where you left off</h3>
              <p v-for="(para, i) in paragraphs(recap.whereYouLeftOff)" :key="'w-' + i" class="text-sm leading-relaxed">
                {{ para }}
              </p>
            </div>

            <!-- Action buttons -->
            <div class="flex items-center gap-2 pt-1 flex-wrap">
              <button
                type="button"
                class="inline-flex items-center gap-1.5 px-3.5 py-2 rounded-lg text-xs font-semibold border"
                :class="speakingId === 'recap' ? 'bg-amber-500/20 border-amber-400/50 text-amber-300' : 'bg-fg/10 border-fg/15'"
                @click="toggleSpeak"
              >
                <span class="material-symbols text-base leading-none">{{ speakingId === 'recap' ? 'stop' : 'play_arrow' }}</span>
                <span>{{ speakingId === 'recap' ? 'Stop' : 'Listen' }}</span>
              </button>

              <button
                type="button"
                class="inline-flex items-center gap-1.5 px-3.5 py-2 rounded-lg text-xs font-medium border border-fg/15 bg-fg/5"
                @click="toggleLength"
              >
                <span class="material-symbols text-base leading-none">{{ length === 'short' ? 'unfold_more' : 'unfold_less' }}</span>
                <span>{{ length === 'short' ? 'Longer' : 'Shorter' }}</span>
              </button>
            </div>

            <p v-if="recap.spoilerSafe" class="text-xs text-fg-muted flex items-center gap-1.5 pt-1">
              <span class="material-symbols text-sm leading-none text-success">verified_user</span>
              <span>No spoilers: text before your position only</span>
            </p>
          </template>
        </div>

        <!-- X-RAY TAB -->
        <div v-else-if="activeTab === 'xray'" class="flex-1 min-h-0 overflow-y-auto space-y-3 pb-6">
          <!-- Preparing X-Ray state -->
          <div v-if="xrayPreparing" class="rounded-xl border border-fg/10 bg-fg/5 p-4 space-y-2.5">
            <div class="flex items-center gap-2.5">
              <widgets-spinner-icon class="h-5 w-5 flex-none" />
              <div class="min-w-0">
                <p class="text-sm font-medium">Building X-Ray (first time for this book)</p>
                <p class="text-xs text-fg-muted truncate">
                  Chapter {{ xrayPreparing.done }} of {{ xrayPreparing.total }}
                </p>
              </div>
            </div>
            <div class="h-1.5 w-full rounded-full bg-fg/10 overflow-hidden">
              <div class="h-full bg-amber-400 transition-all duration-500" :style="{ width: xrayPrepPercent + '%' }" />
            </div>
          </div>

          <!-- Loading state -->
          <div v-else-if="xrayLoading" class="py-10 flex flex-col items-center justify-center gap-3 text-fg-muted">
            <widgets-spinner-icon class="h-7 w-7" />
            <p class="text-sm">Loading X-Ray up to your position…</p>
          </div>

          <!-- Error state -->
          <div v-else-if="xrayError" class="rounded-xl border border-error/30 bg-error/10 p-4 space-y-3">
            <p class="text-sm text-error">{{ xrayError }}</p>
            <button type="button" class="px-3 py-1.5 rounded-lg text-xs font-medium border border-fg/20" @click="loadXray">Try again</button>
          </div>

          <!-- Ready state -->
          <template v-else-if="xray">
            <!-- Sub-tabs: People · Places · Terms -->
            <div class="flex items-center gap-1.5 flex-wrap">
              <button
                v-for="cat in xrayCategories"
                :key="cat.id"
                type="button"
                class="px-3 py-1 rounded-lg text-xs font-medium border transition-colors"
                :class="xrayCategory === cat.id ? 'bg-fg/15 border-fg/25 text-fg' : 'border-fg/10 text-fg-muted'"
                @click="xrayCategory = cat.id"
              >
                {{ cat.label }} ({{ cat.count }})
              </button>
            </div>

            <!-- Filter input -->
            <div v-if="xrayTotalCount > 4" class="relative">
              <input
                v-model="xrayFilter"
                type="text"
                placeholder="Filter people, places, terms…"
                class="w-full rounded-lg border border-fg/15 bg-fg/5 px-3 py-2 text-xs text-fg placeholder:text-fg-muted focus:outline-none focus:border-amber-400/60"
              />
              <button v-if="xrayFilter" type="button" class="absolute right-2 top-1.5 text-fg-muted" @click="xrayFilter = ''">
                <span class="material-symbols text-base">close</span>
              </button>
            </div>

            <!-- Entity cards -->
            <div v-if="visibleXrayItems.length" class="space-y-2.5">
              <div
                v-for="item in visibleXrayItems"
                :key="item.id"
                :ref="'xray-' + item.id"
                class="rounded-xl border p-3.5 space-y-1.5 transition-colors"
                :class="focusedId === item.id ? 'border-amber-400/70 bg-amber-500/10' : 'border-fg/10 bg-fg/5'"
              >
                <div class="flex items-baseline justify-between gap-2">
                  <h4 class="text-sm font-semibold">{{ item.name }}</h4>
                  <span class="text-[11px] text-fg-muted whitespace-nowrap">
                    {{ item.mentions }} {{ item.mentions === 1 ? 'mention' : 'mentions' }}
                  </span>
                </div>
                <p v-if="item.aliases && item.aliases.length" class="text-[11px] text-fg-muted">
                  Also known as: {{ item.aliases.join(', ') }}
                </p>
                <p class="text-xs leading-relaxed opacity-90">{{ item.description }}</p>
                <p v-if="item.firstChapterTitle" class="text-[11px] text-fg-muted pt-0.5">
                  First appears: {{ item.firstChapterTitle }}
                </p>
              </div>
            </div>

            <div v-else class="py-8 text-center text-xs text-fg-muted">
              {{ xrayFilter ? 'No matching entries found.' : 'No entries in this category up to your position yet.' }}
            </div>

            <p class="text-xs text-fg-muted flex items-center gap-1.5 pt-1">
              <span class="material-symbols text-sm leading-none text-success">verified_user</span>
              <span>No spoilers: text before your position only</span>
            </p>
          </template>
        </div>

        <!-- ASK TAB -->
        <div v-else-if="activeTab === 'ask'" class="flex-1 min-h-0 flex flex-col">
          <div ref="askScroll" class="flex-1 min-h-0 overflow-y-auto space-y-3 pb-3">
            <!-- Quoted selection context -->
            <div v-if="askSelection && askSelection.text" class="rounded-xl border border-amber-400/30 bg-amber-500/10 p-3 space-y-2">
              <div class="flex items-start justify-between gap-2">
                <p class="text-xs italic leading-relaxed line-clamp-4">“{{ askSelection.text }}”</p>
                <button type="button" class="text-fg-muted p-0.5 flex-none" @click="askSelection = null">
                  <span class="material-symbols text-base leading-none">close</span>
                </button>
              </div>
              <div class="flex items-center gap-1.5 flex-wrap">
                <button
                  type="button"
                  :disabled="askLoading"
                  class="px-2.5 py-1 rounded-full text-[11px] border border-fg/15 bg-bg/60"
                  @click="runAsk({ mode: isSingleWordSelection ? 'define' : 'explain' })"
                >
                  {{ isSingleWordSelection ? 'Define' : 'Explain' }}
                </button>
                <button
                  type="button"
                  :disabled="askLoading"
                  class="px-2.5 py-1 rounded-full text-[11px] border border-fg/15 bg-bg/60"
                  @click="runAsk({ mode: 'translate' })"
                >
                  Translate
                </button>
                <button
                  type="button"
                  :disabled="askLoading"
                  class="px-2.5 py-1 rounded-full text-[11px] border border-fg/15 bg-bg/60"
                  @click="runAsk({ mode: 'free', question: 'Who says this and what is happening here?' })"
                >
                  Who says this?
                </button>
              </div>
            </div>

            <!-- Conversation history -->
            <div v-if="askMessages.length" class="space-y-3">
              <div v-for="(msg, i) in askMessages" :key="i" class="space-y-1">
                <div v-if="msg.role === 'user'" class="flex justify-end">
                  <div class="max-w-[85%] rounded-xl rounded-br-sm bg-amber-500/20 border border-amber-400/30 px-3 py-2 text-xs">
                    {{ msg.display || msg.content }}
                  </div>
                </div>
                <div v-else class="rounded-xl rounded-bl-sm border border-fg/10 bg-fg/5 px-3.5 py-2.5 space-y-2">
                  <div v-if="msg.warning" class="text-[11px] text-amber-300 flex items-center gap-1">
                    <span class="material-symbols text-sm leading-none">warning</span>
                    <span>{{ msg.warning }}</span>
                  </div>
                  <p v-for="(para, pi) in paragraphs(msg.content)" :key="pi" class="text-sm leading-relaxed">{{ para }}</p>
                  <div class="flex items-center gap-2 pt-0.5">
                    <button
                      type="button"
                      class="inline-flex items-center gap-1 text-[11px] text-fg-muted"
                      @click="speakText(msg.content, msg.language, 'ask-' + i)"
                    >
                      <span class="material-symbols text-sm leading-none">{{ speakingId === 'ask-' + i ? 'stop' : 'play_arrow' }}</span>
                      <span>{{ speakingId === 'ask-' + i ? 'Stop' : 'Listen' }}</span>
                    </button>
                  </div>
                </div>
              </div>
            </div>

            <!-- Empty hint -->
            <div v-else-if="!askLoading && !askError && !(askSelection && askSelection.text)" class="py-8 text-center space-y-2 text-fg-muted">
              <span class="material-symbols text-4xl block opacity-60">chat_bubble_outline</span>
              <p class="text-sm">Ask anything about the book so far.</p>
              <p class="text-xs">Answers only use text before your current position.</p>
            </div>

            <!-- Loading indicator -->
            <div v-if="askLoading || voiceAskActive" class="flex items-center gap-2.5 text-fg-muted py-2">
              <widgets-spinner-icon v-if="voiceState !== 'listening'" class="h-5 w-5" />
              <span v-else class="material-symbols text-lg text-error animate-pulse">mic</span>
              <span class="text-xs">
                {{ voiceState === 'listening' ? 'Listening… speak your question (tap mic when done)' : voiceState === 'speaking' ? 'Speaking answer…' : 'Thinking…' }}
              </span>
            </div>

            <!-- Error -->
            <div v-if="askError" class="rounded-xl border border-error/30 bg-error/10 p-3 text-xs text-error">
              {{ askError }}
            </div>

            <p class="text-xs text-fg-muted flex items-center gap-1.5 pt-1">
              <span class="material-symbols text-sm leading-none text-success">verified_user</span>
              <span>No spoilers: text before your position only</span>
            </p>
          </div>

          <!-- Input bar pinned at bottom of Ask tab -->
          <form class="flex items-center gap-2 pt-2 border-t border-fg/10 flex-none" @submit.prevent="submitFreeQuestion">
            <input
              v-model="askInput"
              type="text"
              placeholder="Ask about the book so far…"
              class="flex-1 rounded-xl border border-fg/15 bg-fg/5 px-3 py-2 text-sm text-fg placeholder:text-fg-muted focus:outline-none focus:border-amber-400/60"
            />
            <button
              v-if="isAndroid"
              type="button"
              aria-label="Ask by voice"
              class="p-2 rounded-xl border flex items-center justify-center flex-none"
              :class="
                voiceState === 'listening'
                  ? 'bg-error/20 border-error/50 text-error animate-pulse'
                  : voiceAskActive
                    ? 'bg-amber-500/20 border-amber-400/50 text-amber-300'
                    : canVoiceAsk
                      ? 'border-fg/15 bg-fg/5 text-fg'
                      : 'border-fg/15 bg-fg/5 text-fg-muted opacity-45'
              "
              @click="toggleSheetVoiceAsk"
            >
              <span class="material-symbols text-xl leading-none">{{ voiceState === 'speaking' ? 'stop' : 'mic' }}</span>
            </button>
            <button
              type="submit"
              :disabled="askLoading || voiceAskActive || !askInput.trim()"
              class="px-3.5 py-2 rounded-xl text-xs font-semibold bg-amber-500/25 text-amber-300 border border-amber-400/40 disabled:opacity-40"
            >
              Ask
            </button>
          </form>
        </div>
      </div>
    </div>
  </modals-fullscreen-modal>
</template>

<script>
import { AbsAudioPlayer, AbsTts, AbsVoice } from '@/plugins/capacitor'

const PREP_POLL_MS = 1500

export default {
  props: {
    value: Boolean,
    itemId: String,
    title: String,
    position: Object,
    lastReadAt: Number,
    progress: Number,
    theme: String,
    initialTab: {
      type: String,
      default: 'recap'
    },
    focusEntityId: String,
    askContext: Object
  },
  data() {
    return {
      activeTab: 'recap',
      aiStatus: null,
      statusLoading: false,
      statusError: null,
      loading: false,
      preparing: null,
      recap: null,
      error: null,
      length: 'short',
      speaking: false,
      speakingId: null,
      usingServerTts: false,
      pollTimer: null,
      ttsListener: null,
      voiceState: 'idle',
      voiceMode: '',
      voiceStateListener: null,
      voiceResultListener: null,
      voiceErrorListener: null,
      requestSeq: 0,
      // X-Ray tab state
      xray: null,
      xrayLoading: false,
      xrayPreparing: null,
      xrayError: null,
      xrayCategory: 'people',
      xrayFilter: '',
      xrayPollTimer: null,
      xraySeq: 0,
      focusedId: null,
      // Ask tab state
      askSelection: null,
      askMessages: [],
      askInput: '',
      askLoading: false,
      askError: null,
      askSeq: 0
    }
  },
  computed: {
    show: {
      get() {
        return this.value
      },
      set(val) {
        this.$emit('input', val)
      }
    },
    resolvedTheme() {
      return this.theme || document.documentElement.dataset.theme || 'dark'
    },
    tabs() {
      return [
        { id: 'recap', label: 'Recap' },
        { id: 'xray', label: 'X-Ray' },
        { id: 'ask', label: 'Ask' }
      ]
    },
    aiDisabledMessage() {
      if (!this.aiStatus) return null
      if (!this.aiStatus.enabled || !this.aiStatus.configured) return 'AI is turned off on your Lectern server.'
      if (!this.aiStatus.allowed) return 'AI features are restricted to admins on your Lectern server.'
      if (this.activeTab === 'recap' && !this.aiStatus.features?.recap) return 'Recap is turned off in Lectern AI settings.'
      if (this.activeTab === 'xray' && !this.aiStatus.features?.xray) return 'X-Ray is turned off in Lectern AI settings.'
      if (this.activeTab === 'ask' && !this.aiStatus.features?.ask) return 'Ask is turned off in Lectern AI settings.'
      return null
    },
    isSingleWordSelection() {
      const t = (this.askSelection?.text || '').trim()
      return Boolean(t && !/\s/.test(t))
    },
    isAndroid() {
      return this.$platform === 'android'
    },
    canVoiceAsk() {
      return Boolean(this.aiStatus?.voice?.stt) && this.isAndroid
    },
    voiceAskActive() {
      return this.voiceMode === 'ask' && this.voiceState !== 'idle'
    },
    prepPercent() {
      if (!this.preparing || !this.preparing.total) return 10
      return Math.max(5, Math.min(100, Math.round((this.preparing.done / this.preparing.total) * 100)))
    },
    xrayPrepPercent() {
      if (!this.xrayPreparing || !this.xrayPreparing.total) return 10
      return Math.max(5, Math.min(100, Math.round((this.xrayPreparing.done / this.xrayPreparing.total) * 100)))
    },
    xrayCategories() {
      return [
        { id: 'people', label: 'People', count: this.xray?.people?.length || 0 },
        { id: 'places', label: 'Places', count: this.xray?.places?.length || 0 },
        { id: 'terms', label: 'Terms', count: this.xray?.terms?.length || 0 }
      ]
    },
    xrayTotalCount() {
      return (this.xray?.people?.length || 0) + (this.xray?.places?.length || 0) + (this.xray?.terms?.length || 0)
    },
    visibleXrayItems() {
      if (!this.xray) return []
      const q = this.xrayFilter.trim().toLowerCase()
      if (q) {
        const all = [...(this.xray.people || []), ...(this.xray.places || []), ...(this.xray.terms || [])]
        return all.filter((e) => {
          const hay = [e.name, ...(e.aliases || []), e.description].join(' ').toLowerCase()
          return hay.includes(q)
        })
      }
      return this.xray[this.xrayCategory] || []
    },
    metaLine() {
      const parts = []
      if (this.lastReadAt) {
        const days = Math.floor((Date.now() - this.lastReadAt) / 86_400_000)
        if (days >= 2) parts.push(`Last read ${days} days ago`)
        else if (days === 1) parts.push('Last read yesterday')
      }
      const pct = this.recap?.position?.progress ?? this.progress
      if (Number.isFinite(pct) && pct > 0) {
        parts.push(`${Math.round(pct * 100)}%`)
      }
      if (this.recap?.position?.chapterTitle) {
        parts.push(this.recap.position.chapterTitle)
      }
      return parts.join(' · ')
    }
  },
  watch: {
    value(open) {
      if (open) {
        this.activeTab = this.initialTab || 'recap'
        this.openSheet()
      } else {
        this.cleanup()
      }
    },
    activeTab(tab) {
      if (!this.show || !this.aiStatus || this.aiDisabledMessage) return
      if (tab === 'recap' && !this.recap && !this.loading && !this.preparing) {
        this.loadRecap()
      } else if (tab === 'xray' && !this.xray && !this.xrayLoading && !this.xrayPreparing) {
        this.loadXray()
      }
    }
  },
  methods: {
    paragraphs(text) {
      return String(text || '')
        .split(/\n+/)
        .map((p) => p.trim())
        .filter(Boolean)
    },
    async openSheet() {
      this.statusError = null
      this.error = null
      this.preparing = null
      this.recap = null
      this.xray = null
      this.xrayError = null
      this.xrayPreparing = null
      this.xrayFilter = ''
      this.focusedId = this.focusEntityId || null
      this.askSelection = this.askContext?.selection ? { ...this.askContext.selection } : null
      this.askMessages = []
      this.askInput = ''
      this.askError = null
      this.askLoading = false
      this.aiStatus = null
      this.length = 'short'
      const workerUrl = await this.$readAlong.getWorkerUrl()
      if (!workerUrl) {
        this.statusError = 'No Lectern server configured (Settings).'
        return
      }
      this.statusLoading = true
      try {
        this.aiStatus = await this.$readAlong.aiStatus()
      } catch (err) {
        this.statusLoading = false
        this.statusError = err?.message || `Can't reach Lectern server at ${workerUrl}`
        return
      }
      this.statusLoading = false
      if (!this.aiDisabledMessage) {
        if (this.activeTab === 'recap') this.loadRecap()
        else if (this.activeTab === 'xray') this.loadXray()
        else if (this.activeTab === 'ask' && this.askContext?.autoRun) {
          this.runAsk({ mode: this.askContext.mode || 'explain', question: this.askContext.question || '' })
        }
      }
    },
    submitFreeQuestion() {
      const q = this.askInput.trim()
      if (!q || this.askLoading) return
      this.askInput = ''
      this.runAsk({ mode: 'free', question: q })
    },
    async runAsk({ mode = 'free', question = '' } = {}) {
      if (!this.itemId) return
      const seq = ++this.askSeq
      this.askError = null
      this.askLoading = true

      const labelByMode = { translate: 'Translate selection', define: 'Define selection', explain: 'Explain selection' }
      const userDisplay = question || labelByMode[mode] || 'Explain selection'
      const historyPayload = this.askMessages.map((m) => ({ role: m.role, content: m.content }))
      const userMsg = { role: 'user', content: userDisplay, display: userDisplay }
      this.askMessages.push(userMsg)

      try {
        const lang = this.$languageCodes?.current || document.documentElement.lang || navigator.language || 'en'
        const res = await this.$readAlong.ask(this.itemId, {
          pos: this.position,
          selection: this.askSelection,
          question,
          mode,
          history: historyPayload,
          lang
        })
        if (seq !== this.askSeq || !this.show) return
        this.askMessages.push({
          role: 'assistant',
          content: res.answer,
          warning: res.warning || null,
          language: res.language || lang
        })
        this.scrollAskToBottom()
      } catch (err) {
        if (seq !== this.askSeq || !this.show) return
        // Remove the unanswered user bubble so retries don't send orphan turns in history
        const idx = this.askMessages.indexOf(userMsg)
        if (idx !== -1) this.askMessages.splice(idx, 1)
        this.askError = err?.message || 'Could not get an answer'
      } finally {
        if (seq === this.askSeq) this.askLoading = false
      }
    },
    scrollAskToBottom() {
      this.$nextTick(() => {
        const el = this.$refs.askScroll
        if (el) el.scrollTop = el.scrollHeight
      })
    },
    async toggleSheetVoiceAsk() {
      if (this.voiceState === 'listening') {
        await AbsVoice.finishListening().catch(() => {})
        return
      }
      if (this.voiceState !== 'idle') {
        await AbsVoice.stopVoice().catch(() => {})
        return
      }
      if (!this.canVoiceAsk) {
        this.askError = 'Voice input needs Speech-to-Text (STT) configured in your Lectern server (Settings → AI → Voice).'
        return
      }
      this.askError = null
      this.stopSpeak()
      try {
        const perm = await AbsVoice.requestMicPermission()
        if (!perm?.granted) {
          this.askError = 'Microphone permission is needed to ask by voice.'
          return
        }
        await AbsVoice.startVoiceAsk({
          itemId: this.itemId,
          sentence: this.position?.sentence || undefined,
          cfi: this.position?.cfi || undefined,
          time: Number.isFinite(Number(this.position?.time)) ? Number(this.position.time) : undefined,
          fraction: Number.isFinite(Number(this.position?.fraction))
            ? Number(this.position.fraction)
            : Number.isFinite(Number(this.progress))
              ? Number(this.progress)
              : undefined,
          autoResume: false
        })
      } catch (err) {
        this.askError = err?.message || 'Could not start voice question'
      }
    },
    async speakText(text, lang, id = 'recap') {
      if (this.speaking && this.speakingId === id) {
        this.stopSpeak()
        return
      }
      if (!text) return
      this.stopSpeak()
      if (this.$store.state.playerIsPlaying) {
        await AbsAudioPlayer.pausePlayer().catch(() => {})
      }
      const resolvedLang = lang || this.$languageCodes?.current || 'en'
      this.speaking = true
      this.speakingId = id

      // Prefer configured server TTS (Piper / Kokoro / OpenAI) on Android; fall back to device TTS
      if (this.aiStatus?.voice?.tts && this.$platform === 'android') {
        this.usingServerTts = true
        try {
          const res = await AbsVoice.speakServer({ text, lang: resolvedLang })
          if (res?.cancelled) {
            this.usingServerTts = false
            return
          }
          return
        } catch {
          this.usingServerTts = false
          // Only fall back to device TTS if the user didn't tap Stop while fetching
          if (!this.speaking || this.speakingId !== id) return
        }
      }

      try {
        this.usingServerTts = false
        this.speaking = true
        this.speakingId = id
        await AbsTts.speak({ text, lang: resolvedLang })
      } catch (err) {
        this.speaking = false
        this.speakingId = null
        this.$toast.error(err?.message || 'Could not start speech playback')
      }
    },
    async loadXray() {
      if (!this.itemId) return
      clearTimeout(this.xrayPollTimer)
      const seq = ++this.xraySeq
      this.xrayLoading = !this.xrayPreparing
      this.xrayError = null

      try {
        const lang = this.$languageCodes?.current || document.documentElement.lang || navigator.language || 'en'
        const res = await this.$readAlong.xray(this.itemId, {
          pos: this.position,
          prepare: 'async',
          lang
        })
        if (seq !== this.xraySeq || !this.show) return

        if (res?.status === 'preparing') {
          this.xrayLoading = false
          this.xrayPreparing = {
            done: res.done || 0,
            total: res.total || 1
          }
          this.xrayPollTimer = setTimeout(() => this.loadXray(), PREP_POLL_MS)
          return
        }

        this.xrayPreparing = null
        this.xrayLoading = false
        this.xray = res
        this.$emit('xray-loaded', res)
        this.selectInitialXrayCategory()
      } catch (err) {
        if (seq !== this.xraySeq || !this.show) return
        this.xrayPreparing = null
        this.xrayLoading = false
        this.xrayError = err?.message || 'Could not load X-Ray'
      }
    },
    selectInitialXrayCategory() {
      if (!this.xray) return
      if (this.focusedId) {
        for (const cat of ['people', 'places', 'terms']) {
          if ((this.xray[cat] || []).some((e) => e.id === this.focusedId)) {
            this.xrayCategory = cat
            this.$nextTick(() => {
              const ref = this.$refs['xray-' + this.focusedId]
              const el = Array.isArray(ref) ? ref[0] : ref
              el?.scrollIntoView?.({ behavior: 'smooth', block: 'center' })
            })
            return
          }
        }
      }
      if ((this.xray.people || []).length) this.xrayCategory = 'people'
      else if ((this.xray.places || []).length) this.xrayCategory = 'places'
      else if ((this.xray.terms || []).length) this.xrayCategory = 'terms'
    },
    async loadRecap() {
      if (!this.itemId) return
      clearTimeout(this.pollTimer)
      const seq = ++this.requestSeq
      this.loading = !this.preparing
      this.error = null

      try {
        const lang = this.$languageCodes?.current || document.documentElement.lang || navigator.language || 'en'
        const res = await this.$readAlong.recap(this.itemId, {
          pos: this.position,
          length: this.length,
          prepare: 'async',
          lang
        })
        if (seq !== this.requestSeq || !this.show) return

        if (res?.status === 'preparing') {
          this.loading = false
          this.preparing = {
            done: res.done || 0,
            total: res.total || 1
          }
          this.pollTimer = setTimeout(() => this.loadRecap(), PREP_POLL_MS)
          return
        }

        this.preparing = null
        this.loading = false
        this.recap = res
      } catch (err) {
        if (seq !== this.requestSeq || !this.show) return
        this.preparing = null
        this.loading = false
        this.error = err?.message || 'Could not load recap'
      }
    },
    toggleLength() {
      this.stopSpeak()
      this.length = this.length === 'short' ? 'long' : 'short'
      this.recap = null
      this.loadRecap()
    },
    async toggleSpeak() {
      if (!this.recap) return
      const spoken = [this.recap.previously, this.recap.whereYouLeftOff].filter(Boolean).join('\n\n')
      return this.speakText(spoken, this.recap.language || this.$languageCodes?.current || 'en', 'recap')
    },
    stopSpeak() {
      if (this.speaking || this.speakingId) {
        this.speaking = false
        this.speakingId = null
        this.usingServerTts = false
        AbsTts.stop().catch(() => {})
        if (this.voiceMode === 'speak' && this.voiceState !== 'idle') {
          AbsVoice.stopVoice().catch(() => {})
        }
      }
    },
    cleanup() {
      this.requestSeq++
      this.xraySeq++
      this.askSeq++
      clearTimeout(this.pollTimer)
      clearTimeout(this.xrayPollTimer)
      this.pollTimer = null
      this.xrayPollTimer = null
      this.statusLoading = false
      this.preparing = null
      this.loading = false
      this.xrayPreparing = null
      this.xrayLoading = false
      this.askLoading = false
      if (this.voiceAskActive) {
        AbsVoice.stopVoice().catch(() => {})
      }
      this.stopSpeak()
    }
  },
  async mounted() {
    try {
      this.ttsListener = await AbsTts.addListener('onTtsState', ({ speaking }) => {
        if (this.voiceMode === 'speak' && this.voiceState !== 'idle') return
        this.speaking = Boolean(speaking)
        if (!speaking) this.speakingId = null
      })
    } catch {
      // ignore if listener registration isn't supported
    }
    if (this.$platform === 'android') {
      try {
        this.voiceStateListener = await AbsVoice.addListener('onVoiceState', ({ state, mode }) => {
          this.voiceState = state || 'idle'
          this.voiceMode = mode || ''
          if (this.usingServerTts && (mode === 'speak' || (!mode && state === 'idle'))) {
            this.speaking = state === 'speaking'
            if (state === 'idle') {
              this.speakingId = null
              this.usingServerTts = false
            }
          }
        })
        this.voiceResultListener = await AbsVoice.addListener('onVoiceResult', ({ mode, transcript, answer, language }) => {
          if (!this.show || mode !== 'ask') return
          if (transcript) {
            this.askMessages.push({ role: 'user', content: transcript, display: transcript })
          }
          if (answer) {
            this.askMessages.push({ role: 'assistant', content: answer, language: language || 'en' })
          }
          if (transcript || answer) this.scrollAskToBottom()
        })
        this.voiceErrorListener = await AbsVoice.addListener('onVoiceError', ({ mode, message }) => {
          if (!this.show || mode !== 'ask') return
          if (message) this.askError = message
        })
      } catch {
        // ignore
      }
    }
  },
  beforeDestroy() {
    this.cleanup()
    this.ttsListener?.remove?.()
    this.voiceStateListener?.remove?.()
    this.voiceResultListener?.remove?.()
    this.voiceErrorListener?.remove?.()
  }
}
</script>
