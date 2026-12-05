<template>
  <div class="scheduled-tasks-view">
    <div class="view-header">
      <div class="title-row">
        <div class="title-meta-left">
          <h2>定时任务</h2>
          <p class="subtitle-lbl">一个入口管理两类定时能力：系统内置任务，以及按周期自动生成的待办模板</p>
        </div>
      </div>
    </div>

    <div class="tab-bar">
      <button class="tab-btn" :class="{ active: tab === 'system' }" @click="tab = 'system'">系统任务</button>
      <button class="tab-btn" :class="{ active: tab === 'todo' }" @click="tab = 'todo'">定时待办</button>
    </div>

    <SystemTasksView v-if="tab === 'system'" embedded />
    <TodoTemplateView v-else embedded />
  </div>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import SystemTasksView from '@/views/todo/SystemTasksView.vue'
import TodoTemplateView from '@/views/todo/TodoTemplateView.vue'

/** 当前分区：系统任务 / 定时待办 */
const tab = ref<'system' | 'todo'>('system')
</script>

<style scoped>
.scheduled-tasks-view {
  display: flex;
  flex-direction: column;
  max-width: 1100px;
  margin: 0 auto;
  padding-bottom: 60px;
}
.view-header {
  background-color: var(--bg-card);
  border-radius: var(--radius-lg);
  padding: 24px 32px;
  margin-bottom: 16px;
  box-shadow: var(--shadow-sm);
  border: 1px solid var(--border-light);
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
.tab-bar {
  display: inline-flex;
  align-self: flex-start;
  padding: 3px;
  background: #f1f5f9;
  border: 1px solid var(--border-light);
  border-radius: 9px;
  margin-bottom: 18px;
}
.tab-btn {
  border: none;
  background: transparent;
  padding: 6px 16px;
  font-size: 13px;
  font-weight: 700;
  color: var(--text-muted);
  border-radius: 6px;
  cursor: pointer;
  transition: all 0.15s;
}
.tab-btn:hover {
  color: #2563eb;
}
.tab-btn.active {
  background: #fff;
  color: #2563eb;
  box-shadow: 0 1px 3px rgba(15, 23, 42, 0.08);
}
</style>
