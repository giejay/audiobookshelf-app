<template>
  <div v-if="activeJob || message" class="mt-3">
    <!-- actively building -->
    <div v-if="activeJob" class="px-4 py-3 bg-primary rounded-md">
      <div class="flex items-center">
        <p class="text-sm flex-grow">{{ activeJob.status === 'queued' ? 'Read-along queued' : `Building read-along: ${stageLabel}` }}</p>
        <p class="text-sm font-mono">{{ Math.round((activeJob.progress || 0) * 100) }}%</p>
        <button type="button" class="flex ml-3" @click="cancel"><span class="material-symbols text-xl">close</span></button>
      </div>
      <div class="w-full h-1 bg-white/10 rounded mt-2 overflow-hidden">
        <div class="h-full bg-success transition-all" :style="{ width: Math.round((activeJob.progress || 0) * 100) + '%' }" />
      </div>
    </div>

    <p v-if="message" class="text-xs mt-2" :class="messageIsError ? 'text-error' : 'text-fg-muted'">{{ message }}</p>
  </div>
</template>

<script>
const POLL_MS = 5000

export default {
  props: {
    libraryItem: {
      type: Object,
      default: () => {}
    }
  },
  data() {
    return {
      workerUrl: null,
      job: null,
      starting: false,
      message: '',
      messageIsError: false,
      pollTimer: null
    }
  },
  computed: {
    readAlongFile() {
      return this.$readAlong.findFile(this.libraryItem)
    },
    canBuild() {
      return this.$readAlong.canBuild(this.libraryItem)
    },
    activeJob() {
      return this.job && ['queued', 'running'].includes(this.job.status) ? this.job : null
    },
    stageLabel() {
      const stage = this.job?.stage
      if (stage === 'audio') return 'preparing audio'
      if (stage === 'emissions') return 'listening'
      if (stage === 'align') return 'matching text'
      if (stage === 'write') return 'saving'
      return 'starting'
    },
    statusSummary() {
      return {
        hasWorker: Boolean(this.workerUrl),
        hasReadAlong: Boolean(this.readAlongFile),
        canBuild: Boolean(this.workerUrl && this.canBuild),
        active: Boolean(this.activeJob || this.starting)
      }
    }
  },
  watch: {
    readAlongFile(file) {
      if (file && this.job?.status === 'done') this.message = ''
    },
    statusSummary: {
      immediate: true,
      handler(val) {
        this.$emit('state', val)
      }
    }
  },
  methods: {
    async build(force = false) {
      if (this.starting || this.activeJob) return
      this.starting = true
      this.message = ''
      try {
        this.job = await this.$readAlong.startJob(this.libraryItem.id, force === true)
        this.poll()
      } catch (error) {
        this.showError(error)
      } finally {
        this.starting = false
      }
    },
    rebuild() {
      return this.build(true)
    },
    async cancel() {
      if (!this.job) return
      try {
        const job = await this.$readAlong.cancelJob(this.job.id)
        clearTimeout(this.pollTimer)
        this.job = { ...job, status: 'cancelled' }
        this.message = ''
      } catch (error) {
        this.showError(error)
      }
    },
    showError(error) {
      this.message = error.message
      this.messageIsError = true
    },
    poll() {
      clearTimeout(this.pollTimer)
      if (!this.activeJob) return this.jobFinished()
      this.pollTimer = setTimeout(async () => {
        try {
          this.job = await this.$readAlong.getJob(this.job.id)
        } catch (error) {
          console.error('[ReadAlong] poll failed', error)
        }
        this.poll()
      }, POLL_MS)
    },
    jobFinished() {
      const job = this.job
      if (!job) return
      this.messageIsError = job.status === 'failed'
      if (job.status === 'failed') this.message = `Read-along failed: ${job.error}`
      else if (job.status === 'skipped' && !this.readAlongFile) this.message = 'The read-along is up to date; it appears after the next library scan.'
      else if (job.status === 'done' && !this.readAlongFile) {
        this.message = job.result?.rescan?.ok ? 'Read-along ready.' : 'Read-along ready; it appears after the next library scan.'
        this.$emit('refresh')
      } else this.message = ''
    },
    async init() {
      this.workerUrl = await this.$readAlong.getWorkerUrl()
      if (!this.workerUrl || !this.canBuild) return
      try {
        const job = await this.$readAlong.latestJob(this.libraryItem.id)
        if (job && ['queued', 'running', 'failed'].includes(job.status)) {
          this.job = job
          this.poll()
        }
      } catch (error) {
        console.warn('[ReadAlong] could not reach worker', error.message)
      }
    }
  },
  mounted() {
    this.init()
  },
  beforeDestroy() {
    clearTimeout(this.pollTimer)
  }
}
</script>
