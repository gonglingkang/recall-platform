<template>
  <div class="system-tasks-view" :class="{ embedded: props.embedded }">
    <div v-if="!embedded" class="view-header">
      <div class="title-row">
        <div class="title-meta-left">
          <h2>系统任务</h2>
          <p class="subtitle-lbl">平台内置的定时任务：可查看计划与上次执行结果、暂停任务或立即执行一次</p>
        </div>
        <button class="refresh-btn" :disabled="loading" @click="loadTasks">
          <svg xmlns="http://www.w3.org/2000/svg" fill="none" viewBox="0 0 24 24" stroke-width="2.2" stroke="currentColor" style="width: 13px; height: 13px;">
            <path stroke-linecap="round" stroke-linejoin="round" d="M16.023 9.348h4.992v-.001M2.985 19.644v-4.992m0 0h4.992m-4.993 0l3.181 3.183a8.25 8.25 0 0013.803-3.7M4.031 9.865a8.25 8.25 0 0113.803-3.7l3.181 3.182m0-4.991v4.99" />
          </svg>
          刷新
        </button>
      </div>
    </div>
    <div v-else class="embedded-toolbar">
      <p class="subtitle-lbl">平台内置的定时任务：可查看计划与上次执行结果、暂停任务或立即执行一次</p>
      <button class="refresh-btn" :disabled="loading" @click="loadTasks">刷新</button>
    </div>

    <div v-if="loading && tasks.length === 0" class="state-hint">加载中…</div>
    <div v-else class="task-groups">
      <div v-for="g in groups" :key="g.key" class="task-group">
        <div class="group-title">
          <span class="group-dot" :class="g.key.toLowerCase()"></span>
          {{ g.title }}
        </div>
        <div class="task-list">
          <div v-for="t in g.items" :key="t.key" class="task-card">
        <div class="task-main">
          <div class="task-title-row">
            <span class="task-title">{{ t.title }}</span>
            <span class="schedule-badge">{{ t.schedule }}</span>
            <span v-if="t.enabled" class="state-badge on">已启用</span>
            <span v-else class="state-badge off">已停用</span>
          </div>
          <div class="task-desc">{{ t.description }}</div>
          <div class="task-last-run">
            <span class="run-dot" :class="lastStatusClass(t)"></span>
            <span v-if="t.lastRunAt">上次执行：{{ formatTime(t.lastRunAt) }} · {{ t.lastMessage || statusText(t.lastStatus) }}</span>
            <span v-else>还没有执行记录</span>
          </div>
        </div>
        <div class="task-actions">
          <button v-if="t.category === 'WECOM'" class="format-btn" @click="openFormat(t)">查看格式</button>
          <button
            class="toggle-btn"
            :class="{ on: t.enabled }"
            :title="t.enabled ? '点击停用（自动执行会跳过）' : '点击启用'"
            @click="toggleTask(t)"
          >
            <span class="toggle-knob"></span>
          </button>
          <button class="run-btn" :disabled="running[t.key]" @click="runTask(t)">
            <span v-if="running[t.key]" class="spinner"></span>
            {{ running[t.key] ? '执行中…' : '立即执行' }}
          </button>
        </div>
          </div>
        </div>
      </div>
    </div>

    <!-- 消息格式预览（格式示例，不是固定模板） -->
    <div v-if="formatModal.isOpen" class="modal-overlay" @click.self="formatModal.isOpen = false">
      <div class="modal-content" style="max-width: 640px; width: 95%; max-height: 82vh; display: flex; flex-direction: column;">
        <h3>{{ formatModal.title }} · 消息格式</h3>
        <div v-if="formatModal.loading" class="state-hint" style="padding: 24px;">加载中…</div>
        <pre v-else class="format-preview">{{ formatModal.content || '该任务没有消息格式' }}</pre>
        <p class="format-note">这是大概的格式示例，不是固定模板；实际内容由生成逻辑产出，条目数量和内容会随当天数据变化。</p>
        <div class="modal-actions">
          <button class="btn btn-secondary" @click="formatModal.isOpen = false">关闭</button>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, computed, onMounted } from 'vue'
import request from '@/api/request'

/** 嵌入「定时任务」页面时隐藏自身页头，只保留操作入口 */
const props = defineProps<{ embedded?: boolean }>()

interface SystemTaskItem {
  key: string
  category: string
  categoryTitle: string
  title: string
  description: string
  schedule: string
  enabled: boolean
  lastRunAt: string | null
  lastStatus: number | null
  lastMessage: string | null
}

/** 分类分组：OA → 企微 → 系统 */
const CATEGORY_ORDER = ['OA', 'WECOM', 'SYSTEM']
const groups = computed(() => {
  const map = new Map<string, SystemTaskItem[]>()
  for (const t of tasks.value) {
    const key = t.category || 'SYSTEM'
    if (!map.has(key)) map.set(key, [])
    map.get(key)!.push(t)
  }
  return CATEGORY_ORDER
    .filter(key => map.has(key))
    .map(key => ({ key, title: map.get(key)![0].categoryTitle || key, items: map.get(key)! }))
})

const tasks = ref<SystemTaskItem[]>([])
const loading = ref(false)
const running = reactive<Record<string, boolean>>({})

const toast = (text: string, type?: string) => {
  window.dispatchEvent(new CustomEvent('app-toast', { detail: type ? { text, type } : { text } }))
}

const pad = (n: number) => String(n).padStart(2, '0')
const formatTime = (iso: string) => {
  const d = new Date(iso)
  if (isNaN(d.getTime())) return iso
  return `${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}

const statusText = (status: number | null) =>
  status === 2 ? '成功' : status === 3 ? '失败' : status === 1 ? '运行中' : ''

const lastStatusClass = (t: SystemTaskItem) =>
  t.lastStatus === 2 ? 'ok' : t.lastStatus === 3 ? 'fail' : 'none'

const loadTasks = async () => {
  loading.value = true
  try {
    const res = await request.get('/api/system-tasks')
    tasks.value = (res.data as SystemTaskItem[]) || []
  } catch {
    // 拦截器统一 toast
  } finally {
    loading.value = false
  }
}

const toggleTask = async (t: SystemTaskItem) => {
  const target = !t.enabled
  try {
    await request.put(`/api/system-tasks/${t.key}/enabled`, { enabled: target })
    t.enabled = target
    toast(target ? `已启用「${t.title}」` : `已停用「${t.title}」，自动执行会跳过`)
  } catch {
    // 拦截器统一 toast
  }
}

// ---- 消息格式预览（格式示例，不是固定模板） ----
const formatModal = reactive({ isOpen: false, title: '', content: '', loading: false })

const openFormat = async (t: SystemTaskItem) => {
  formatModal.title = t.title
  formatModal.content = ''
  formatModal.isOpen = true
  formatModal.loading = true
  try {
    const res = await request.get(`/api/system-tasks/${t.key}/format`)
    formatModal.content = (res.data as string) || ''
  } catch {
    // 拦截器统一 toast
  } finally {
    formatModal.loading = false
  }
}

const runTask = async (t: SystemTaskItem) => {
  if (running[t.key]) return
  running[t.key] = true
  try {
    // 部分任务需要登录 OA，耗时 1-3 分钟
    const res = await request.post(`/api/system-tasks/${t.key}/run`, {}, { timeout: 300_000 })
    const updated = res.data as SystemTaskItem
    toast(updated?.lastMessage ? `已执行：${updated.lastMessage}` : '已执行')
    await loadTasks()
  } catch {
    // 拦截器统一 toast
    await loadTasks()
  } finally {
    running[t.key] = false
  }
}

onMounted(loadTasks)
</script>

<style scoped>
.system-tasks-view {
  display: flex;
  flex-direction: column;
  max-width: 1100px;
  margin: 0 auto;
  padding-bottom: 60px;
}
/* 嵌入「定时任务」页时由外层控制宽度，避免 margin:auto 在 flex 列里收缩成内容宽度 */
.system-tasks-view.embedded {
  width: 100%;
  max-width: none;
  margin: 0;
  padding-bottom: 0;
}
.view-header {
  background-color: var(--bg-card);
  border-radius: var(--radius-lg);
  padding: 24px 32px;
  margin-bottom: 20px;
  box-shadow: var(--shadow-sm);
  border: 1px solid var(--border-light);
}
.embedded-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 16px;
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
.refresh-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 32px;
  padding: 0 14px;
  font-size: 12.5px;
  font-weight: 700;
  color: #2563eb;
  background: #eff6ff;
  border: 1px solid rgba(37, 99, 235, 0.25);
  border-radius: 8px;
  cursor: pointer;
}
.refresh-btn:hover:not(:disabled) { background: #dbeafe; }
.refresh-btn:disabled { opacity: 0.6; cursor: not-allowed; }

.state-hint {
  background: var(--bg-card);
  border: 1px dashed var(--border-medium);
  border-radius: var(--radius-md);
  padding: 40px 24px;
  text-align: center;
  font-size: 13px;
  color: var(--text-muted);
}

.task-list { display: flex; flex-direction: column; gap: 12px; }
.task-groups { display: flex; flex-direction: column; gap: 22px; }
.task-group { display: flex; flex-direction: column; gap: 10px; }
.group-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  font-weight: 800;
  color: var(--text-main);
  padding-left: 2px;
}
.group-dot { width: 8px; height: 8px; border-radius: 50%; background: #94a3b8; }
.group-dot.oa { background: #2563eb; }
.group-dot.wecom { background: #16a34a; }
.group-dot.system { background: #7c3aed; }
.task-card {
  display: flex;
  align-items: flex-start;
  gap: 16px;
  background-color: var(--bg-card);
  border: 1px solid var(--border-light);
  border-left: 3px solid #2563eb;
  border-radius: var(--radius-md);
  padding: 16px 18px;
}
.task-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 6px; }
.task-title-row { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.task-title { font-size: 14px; font-weight: 700; color: var(--text-main); }
.schedule-badge {
  font-size: 11px;
  font-weight: 600;
  color: #475569;
  background: #f1f5f9;
  padding: 1px 8px;
  border-radius: 4px;
}
.state-badge { font-size: 10.5px; font-weight: 800; padding: 1px 7px; border-radius: 4px; }
.state-badge.on { color: #15803d; background: #dcfce7; }
.state-badge.off { color: #64748b; background: #e2e8f0; }
.task-desc { font-size: 12.5px; color: var(--text-muted); }
.task-last-run {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--text-muted);
  flex-wrap: wrap;
}
.run-dot { width: 7px; height: 7px; border-radius: 50%; background: #cbd5e1; flex-shrink: 0; }
.run-dot.ok { background: #16a34a; }
.run-dot.fail { background: #dc2626; }

.task-actions { display: flex; align-items: center; gap: 10px; flex-shrink: 0; }
.toggle-btn {
  position: relative;
  width: 40px;
  height: 22px;
  border-radius: 999px;
  border: none;
  background: #cbd5e1;
  cursor: pointer;
  transition: background 0.15s;
  padding: 0;
}
.toggle-btn.on { background: #2563eb; }
.toggle-knob {
  position: absolute;
  top: 2px;
  left: 2px;
  width: 18px;
  height: 18px;
  border-radius: 50%;
  background: #fff;
  transition: transform 0.15s;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.2);
}
.toggle-btn.on .toggle-knob { transform: translateX(18px); }
.run-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 30px;
  padding: 0 12px;
  font-size: 12.5px;
  font-weight: 700;
  color: #fff;
  background: #2563eb;
  border: none;
  border-radius: 6px;
  cursor: pointer;
  white-space: nowrap;
}
.run-btn:hover:not(:disabled) { background: #1d4ed8; }
.run-btn:disabled { opacity: 0.65; cursor: not-allowed; }
.format-btn {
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
.format-btn:hover {
  color: #7c3aed;
  border-color: #7c3aed;
}

.modal-overlay {
  position: fixed;
  inset: 0;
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
}
.format-preview {
  margin: 0;
  padding: 14px;
  background: #f8fafc;
  border: 1px solid var(--border-light);
  border-radius: 8px;
  font-size: 12.5px;
  line-height: 1.7;
  color: var(--text-main);
  white-space: pre-wrap;
  overflow: auto;
  max-height: 46vh;
}
.format-note {
  margin: 0;
  font-size: 12px;
  color: var(--text-muted);
  line-height: 1.6;
}
.spinner {
  width: 12px;
  height: 12px;
  border: 2px solid rgba(255, 255, 255, 0.4);
  border-top-color: #fff;
  border-radius: 50%;
  animation: spin 0.8s linear infinite;
}
@keyframes spin { to { transform: rotate(360deg); } }
</style>
