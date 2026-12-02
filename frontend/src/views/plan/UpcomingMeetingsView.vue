<template>
  <div class="upcoming-meetings-view">
    <!-- Header -->
    <div class="view-header">
      <div class="title-row">
        <div class="title-meta-left">
          <h2>待开会议</h2>
          <p class="subtitle-lbl">来自 OA 门户「待办工作」里的会议，每天 08:10 自动同步；白天新建或改期的会议可点右侧刷新</p>
        </div>
        <div class="header-actions">
          <div class="segmented">
            <button :class="{ active: !includeFinished }" :disabled="loading" @click="switchScope(false)">待开</button>
            <button :class="{ active: includeFinished }" :disabled="loading" @click="switchScope(true)">全部</button>
          </div>
          <button class="refresh-btn" :disabled="syncing" @click="syncNow">
            <span v-if="syncing" class="spinner"></span>
            <svg v-else xmlns="http://www.w3.org/2000/svg" fill="none" viewBox="0 0 24 24" stroke-width="2.2" stroke="currentColor" style="width: 13px; height: 13px;">
              <path stroke-linecap="round" stroke-linejoin="round" d="M16.023 9.348h4.992v-.001M2.985 19.644v-4.992m0 0h4.992m-4.993 0l3.181 3.183a8.25 8.25 0 0013.803-3.7M4.031 9.865a8.25 8.25 0 0113.803-3.7l3.181 3.182m0-4.991v4.99" />
            </svg>
            {{ syncing ? '正在从 OA 同步…' : '从OA刷新' }}
          </button>
        </div>
      </div>
    </div>

    <!-- List -->
    <div v-if="loading" class="state-hint">加载中…</div>
    <div v-else-if="meetings.length === 0" class="state-hint">
      {{ includeFinished ? '还没有从 OA 同步到会议。' : '暂无待开会议。' }}点击右上角「从OA刷新」可从 OA 立即抓取（约 10 秒/场）。
    </div>
    <div v-else class="meeting-groups">
      <div v-for="g in groups" :key="g.date" class="meeting-group">
        <div class="group-label">
          <span class="group-date">{{ g.label }}</span>
          <span v-if="g.relative" class="group-relative">{{ g.relative }}</span>
          <span class="group-count">{{ g.items.length }} 场</span>
        </div>

        <div v-for="m in g.items" :key="m.id" class="meeting-card"
             :class="{ finished: m.finished, cancelled: m.status === 1 }">
          <div class="time-badge">
            <span class="time-range">{{ hhmm(m.startTime) }} - {{ hhmm(m.endTime) }}</span>
          </div>

          <div class="meeting-main">
            <div class="meeting-title-row">
              <span class="meeting-title" :title="m.title">{{ m.title }}</span>
              <span v-if="m.status === 1" class="cancelled-badge">已取消</span>
              <span v-else-if="m.finished" class="finished-badge">已参加</span>
              <span v-else class="upcoming-badge">待参加</span>
              <span v-if="m.category" class="cat-badge">{{ m.category }}</span>
            </div>

            <div class="meeting-meta">
              <span v-if="m.location">📍 {{ m.location }}</span>
              <span v-if="m.organizer">发起人 {{ m.organizer }}</span>
            </div>

            <div v-if="m.attendees" class="meeting-attendees">
              与会：{{ attendeeText(m.attendees) }}
            </div>
          </div>

          <div v-if="m.status === 0 && !m.finished" class="meeting-actions">
            <button class="cancel-btn" @click="openCancel(m)">取消会议</button>
          </div>
        </div>
      </div>
    </div>

    <!-- 手动取消确认 -->
    <div v-if="cancelModal.isOpen" class="modal-overlay" @click.self="cancelModal.isOpen = false">
      <div class="modal-content" style="max-width: 420px; width: 95%;">
        <h3>取消会议</h3>
        <p style="margin: 0; font-size: 13px; color: var(--text-muted); line-height: 1.7;">
          确认把「{{ cancelModal.title }}」标记为已取消？只影响平台记录，不会取消 OA 里的会议。
        </p>
        <div class="modal-actions">
          <button class="btn btn-secondary" @click="cancelModal.isOpen = false">返回</button>
          <button class="btn btn-primary" style="background-color: #ef4444; border-color: #ef4444;" :disabled="cancelling" @click="submitCancel">
            确认取消
          </button>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, computed, onMounted } from 'vue'
import request from '@/api/request'

interface MeetingItem {
  id: number
  title: string
  startTime: string
  endTime: string
  location: string | null
  organizer: string | null
  host: string | null
  recorder: string | null
  attendees: string | null
  category: string | null
  content: string | null
  docUrl: string | null
  oaUrl: string | null
  /** 0正常 1已取消 */
  status: number
  statusName: string
  finished: boolean
}

const meetings = ref<MeetingItem[]>([])
const loading = ref(false)
const syncing = ref(false)
const includeFinished = ref(false)

const emitToastMsg = (text: string, type?: string) => {
  window.dispatchEvent(new CustomEvent('app-toast', { detail: type ? { text, type } : { text } }))
}

const pad = (n: number) => String(n).padStart(2, '0')

/** 后端返回 "2026-12-03T09:00:00"（本地时间，无时区后缀） */
const toDate = (iso: string) => new Date(iso)

const hhmm = (iso: string) => {
  const d = toDate(iso)
  return isNaN(d.getTime()) ? '' : `${pad(d.getHours())}:${pad(d.getMinutes())}`
}

const dayKey = (iso: string) => iso.slice(0, 10)

const WEEKDAYS = ['周日', '周一', '周二', '周三', '周四', '周五', '周六']

const dateLabel = (key: string) => {
  const [y, m, d] = key.split('-').map(Number)
  const dt = new Date(y, m - 1, d)
  return `${m}月${d}日 ${WEEKDAYS[dt.getDay()]}`
}

const relativeLabel = (key: string) => {
  const today = new Date()
  const t = new Date(today.getFullYear(), today.getMonth(), today.getDate())
  const [y, m, d] = key.split('-').map(Number)
  const target = new Date(y, m - 1, d)
  const diff = Math.round((target.getTime() - t.getTime()) / 86_400_000)
  if (diff === 0) return '今天'
  if (diff === 1) return '明天'
  if (diff === -1) return '昨天'
  return ''
}

const attendeeText = (s: string) => s.split(/\r?\n/).map(x => x.trim()).filter(Boolean).join('、')

const groups = computed(() => {
  const map = new Map<string, MeetingItem[]>()
  for (const m of meetings.value) {
    const key = dayKey(m.startTime)
    if (!map.has(key)) map.set(key, [])
    map.get(key)!.push(m)
  }
  return [...map.entries()]
    .sort(([a], [b]) => a.localeCompare(b))
    .map(([date, items]) => ({
      date,
      label: dateLabel(date),
      relative: relativeLabel(date),
      items: items.slice().sort((a, b) => a.startTime.localeCompare(b.startTime))
    }))
})

const loadMeetings = async () => {
  loading.value = true
  try {
    const res = await request.get('/api/oa-meetings', { params: { includeFinished: includeFinished.value } })
    meetings.value = (res.data as MeetingItem[]) || []
  } catch {
    // 错误提示已由 request 拦截器统一 toast
  } finally {
    loading.value = false
  }
}

const switchScope = async (finished: boolean) => {
  if (includeFinished.value === finished) return
  includeFinished.value = finished
  await loadMeetings()
}

const syncNow = async () => {
  if (syncing.value) return
  syncing.value = true
  try {
    // 逐条打开 OA 详情，会议多时耗时较长；同步执行，放宽前端超时
    const res = await request.post('/api/oa-meetings/sync', {}, { timeout: 300_000 })
    const count = Number(res.data) || 0
    emitToastMsg(count > 0 ? `已从 OA 同步 ${count} 场会议` : 'OA 待办里暂时没有会议')
    await loadMeetings()
  } catch {
    // 错误提示已由 request 拦截器统一 toast（如 OA 正在同步工时 4802）
  } finally {
    syncing.value = false
  }
}

// ---- 手动取消会议（会议临时取消，不等 OA 同步） ----
const cancelModal = reactive({ isOpen: false, id: 0, title: '' })
const cancelling = ref(false)

const openCancel = (m: MeetingItem) => {
  cancelModal.id = m.id
  cancelModal.title = m.title
  cancelModal.isOpen = true
}

const submitCancel = async () => {
  if (cancelling.value) return
  cancelling.value = true
  try {
    await request.put(`/api/oa-meetings/${cancelModal.id}/cancel`)
    cancelModal.isOpen = false
    emitToastMsg('会议已标记为取消')
    await loadMeetings()
  } catch {
    // 错误提示已由 request 拦截器统一 toast
  } finally {
    cancelling.value = false
  }
}

onMounted(loadMeetings)
</script>

<style scoped>
.upcoming-meetings-view {
  display: flex;
  flex-direction: column;
  /* 与文档中转/个人日报等页面一致的内容区宽度，避免页面铺满整屏 */
  max-width: 1100px;
  margin: 0 auto;
  padding-bottom: 60px;
}

.view-header {
  background-color: var(--bg-card);
  border-radius: var(--radius-lg);
  padding: 24px 32px;
  margin-bottom: 20px;
  box-shadow: var(--shadow-sm);
  border: 1px solid var(--border-light);
}
.title-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 16px;
}
.title-row h2 {
  margin: 0 0 4px 0;
  font-size: 20px;
  font-weight: 800;
  color: var(--text-main);
}
.subtitle-lbl {
  margin: 0;
  font-size: 12.5px;
  color: var(--text-muted);
}
.header-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
}
.segmented {
  display: inline-flex;
  padding: 2px;
  background: #f1f5f9;
  border: 1px solid var(--border-light);
  border-radius: 8px;
}
.segmented button {
  border: none;
  background: transparent;
  padding: 5px 12px;
  font-size: 12.5px;
  font-weight: 700;
  color: var(--text-muted);
  border-radius: 6px;
  cursor: pointer;
}
.segmented button.active {
  background: #fff;
  color: #2563eb;
  box-shadow: 0 1px 3px rgba(15, 23, 42, 0.08);
}
.refresh-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 32px;
  padding: 0 14px;
  font-size: 12.5px;
  font-weight: 700;
  color: #fff;
  background: #2563eb;
  border: none;
  border-radius: 8px;
  cursor: pointer;
  transition: background 0.15s;
}
.refresh-btn:hover:not(:disabled) {
  background: #1d4ed8;
}
.refresh-btn:disabled {
  opacity: 0.65;
  cursor: not-allowed;
}
.spinner {
  width: 12px;
  height: 12px;
  border: 2px solid rgba(255, 255, 255, 0.4);
  border-top-color: #fff;
  border-radius: 50%;
  animation: spin 0.8s linear infinite;
}
@keyframes spin {
  to { transform: rotate(360deg); }
}

.state-hint {
  background: var(--bg-card);
  border: 1px dashed var(--border-medium);
  border-radius: var(--radius-md);
  padding: 40px 24px;
  text-align: center;
  font-size: 13px;
  color: var(--text-muted);
}

.meeting-groups {
  display: flex;
  flex-direction: column;
  gap: 20px;
}
.meeting-group {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.group-label {
  display: flex;
  align-items: baseline;
  gap: 10px;
  padding-left: 2px;
}
.group-date {
  font-size: 14px;
  font-weight: 800;
  color: var(--text-main);
}
.group-relative {
  font-size: 11px;
  font-weight: 800;
  color: #b45309;
  background: #fef3c7;
  padding: 1px 7px;
  border-radius: 4px;
}
.group-count {
  font-size: 12px;
  color: var(--text-muted);
}

.meeting-card {
  display: flex;
  align-items: flex-start;
  gap: 16px;
  background-color: var(--bg-card);
  border: 1px solid var(--border-light);
  border-left: 3px solid #2563eb;
  border-radius: var(--radius-md);
  padding: 14px 18px;
}
.meeting-card.finished {
  border-left-color: #cbd5e1;
  opacity: 0.78;
}
.time-badge {
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 6px 10px;
  background: #eff6ff;
  border-radius: 8px;
  flex-shrink: 0;
}
.meeting-card.finished .time-badge {
  background: #f1f5f9;
}
.time-range {
  font-size: 13px;
  font-weight: 800;
  color: #1d4ed8;
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}
.meeting-main {
  min-width: 0;
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 5px;
}
.meeting-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.meeting-title {
  font-size: 14px;
  font-weight: 700;
  color: var(--text-main);
  text-decoration: none;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  max-width: 100%;
}
.cat-badge {
  font-size: 10.5px;
  font-weight: 700;
  color: #475569;
  background: #f1f5f9;
  padding: 1px 7px;
  border-radius: 4px;
}
.finished-badge {
  font-size: 10.5px;
  font-weight: 800;
  color: #64748b;
  background: #e2e8f0;
  padding: 1px 7px;
  border-radius: 4px;
}
.cancelled-badge {
  font-size: 10.5px;
  font-weight: 800;
  color: #b91c1c;
  background: #fee2e2;
  padding: 1px 7px;
  border-radius: 4px;
}
.upcoming-badge {
  font-size: 10.5px;
  font-weight: 800;
  color: #15803d;
  background: #dcfce7;
  padding: 1px 7px;
  border-radius: 4px;
}
.meeting-card.cancelled {
  border-left-color: #f87171;
  background: #fffafa;
}
.meeting-card.cancelled .time-range {
  color: #b91c1c;
  text-decoration: line-through;
}
.meeting-meta {
  display: flex;
  gap: 14px;
  flex-wrap: wrap;
  font-size: 12px;
  color: var(--text-muted);
}
.meeting-attendees {
  font-size: 12px;
  color: var(--text-muted);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.meeting-actions {
  display: flex;
  align-items: center;
  align-self: center;
  flex-shrink: 0;
  margin-left: auto;
}
.cancel-btn {
  font-size: 12px;
  font-weight: 600;
  color: var(--text-muted);
  background: none;
  border: 1px solid var(--border-medium);
  border-radius: 6px;
  padding: 5px 10px;
  cursor: pointer;
  white-space: nowrap;
}
.cancel-btn:hover {
  color: #ef4444;
  border-color: #ef4444;
}

.modal-overlay {
  position: fixed;
  top: 0;
  left: 0;
  right: 0;
  bottom: 0;
  background: rgba(15, 23, 42, 0.4);
  backdrop-filter: blur(4px);
  display: flex;
  align-items: center;
  justify-content: center;
  z-index: 2100;
}
.modal-content {
  background: #fff;
  border-radius: 14px;
  padding: 24px;
  box-shadow: 0 20px 50px rgba(15, 23, 42, 0.25);
  border: 1px solid var(--border-light);
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.modal-content h3 {
  margin: 0;
  font-size: 16px;
  font-weight: 800;
  color: var(--text-main);
  padding-bottom: 12px;
  border-bottom: 1px solid var(--border-light);
}
.modal-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 2px;
}
</style>
