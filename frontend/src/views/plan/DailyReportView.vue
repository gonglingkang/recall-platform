<template>
  <div class="daily-report-view">
    <!-- View Header (Premium Style) -->
    <div class="view-header premium-card" style="margin-bottom: 24px;">
      <div class="title-row" style="display: flex; justify-content: space-between; align-items: center; width: 100%; flex-wrap: wrap; gap: 16px;">
        <div class="title-meta-left">
          <h2>个人日报</h2>
          <p class="subtitle-lbl">查看并总结本月日常工作内容，按周归档排版</p>
        </div>
        
        <!-- 当月考勤统计（标题框中间，表格形式） -->
        <div v-if="monthSummary" class="stats-bar premium-card" style="flex-shrink: 0;">
          <div class="stats-info">
            <div class="stat-item">
              <span class="stat-lbl">迟到次数</span>
              <span class="stat-val" style="color: #dc2626;">{{ monthSummary.lateCount }}</span>
            </div>
            <div class="stat-divider"></div>
            <div class="stat-item">
              <span class="stat-lbl">请假天数</span>
              <span class="stat-val" style="color: #2563eb;">{{ monthSummary.leaveDays }}</span>
            </div>
            <div class="stat-divider"></div>
            <div class="stat-item">
              <span class="stat-lbl">加班时长(时)</span>
              <span class="stat-val" style="color: #d97706;">{{ monthSummary.overtimeHours }}</span>
            </div>
          </div>
        </div>

        <!-- Right side actions -->
        <div class="header-actions" style="display: flex; flex-direction: column; align-items: center; gap: 10px; flex-wrap: wrap;">

          <!-- Month Selector / Nav -->
          <div class="month-nav" style="display: flex; align-items: center; border: 1.5px solid var(--border-medium); border-radius: var(--radius-md); background: #fff; padding: 2px; overflow: hidden; height: 42px;">
            <button class="nav-arrow-btn" @click.stop="shiftMonth(-1)" title="上一个月" style="border: none; background: none; width: 36px; height: 36px; display: flex; align-items: center; justify-content: center; cursor: pointer; color: var(--text-muted); border-radius: 4px; transition: all 0.2s;">
              <svg xmlns="http://www.w3.org/2000/svg" fill="none" viewBox="0 0 24 24" stroke-width="2.5" stroke="currentColor" style="width: 16px; height: 16px;">
                <path stroke-linecap="round" stroke-linejoin="round" d="M15.75 19.5L8.25 12l7.5-7.5" />
              </svg>
            </button>
            <span style="font-size: 14.5px; font-weight: 700; color: var(--text-main); padding: 0 16px; min-width: 100px; text-align: center; user-select: none;">
              {{ selectedYear }}年{{ selectedMonthNum }}月
            </span>
            <button
              class="nav-arrow-btn"
              @click.stop="shiftMonth(1)"
              title="下一个月"
              :disabled="selectedMonth >= currentMonthStr"
              :style="{
                border: 'none',
                background: 'none',
                width: '36px',
                height: '36px',
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'center',
                color: selectedMonth >= currentMonthStr ? 'var(--text-light)' : 'var(--text-muted)',
                borderRadius: '4px',
                transition: 'all 0.2s',
                opacity: selectedMonth >= currentMonthStr ? 0.35 : 1,
                cursor: selectedMonth >= currentMonthStr ? 'not-allowed' : 'pointer'
              }"
            >
              <svg xmlns="http://www.w3.org/2000/svg" fill="none" viewBox="0 0 24 24" stroke-width="2.5" stroke="currentColor" style="width: 16px; height: 16px;">
                <path stroke-linecap="round" stroke-linejoin="round" d="M8.25 4.5l7.5 7.5-7.5 7.5" />
              </svg>
            </button>
          </div>

          <!-- Holiday Filters Toggle（月份选择器下方） -->
          <label class="filter-toggle-label" style="display: flex; align-items: center; gap: 8px; font-size: 13.5px; color: var(--text-main); cursor: pointer; user-select: none; font-weight: 500;">
            <input type="checkbox" v-model="filterSettings.hideOffDays" style="width: 16px; height: 16px; cursor: pointer;" />
            <span>隐藏周末及节假日</span>
          </label>
        </div>
      </div>
    </div>

    <!-- Empty State -->
    <div v-if="weeklyGroups.length === 0" class="empty-report-state">
      <div class="empty-icon">📂</div>
      <h3>该月份没有可显示的日报日期</h3>
      <p>当前过滤设置隐藏了所有日期，或者本月尚未规划任何工作任务。</p>
    </div>

    <!-- Weekly Groups List -->
    <div v-else class="weekly-groups-container">
      <div v-for="group in weeklyGroups" :key="group.weekNum" class="week-card-box" :class="{ 'has-today': hasToday(group) }">
        <!-- Week Heading -->
        <div class="week-header-row">
          <div class="week-num-badge">第 {{ toChineseNumeral(group.weekNum) }} 周</div>
          <span class="week-range-label">{{ group.weekRangeLabel }}</span>
          <div class="week-sync-area">
            <template v-if="isSyncableWeek(group)">
              <span
                v-if="syncStates[weekKeyOf(group)]"
                class="week-sync-status"
                :class="syncStatusClass(weekKeyOf(group))"
              >
                <!-- 提交提醒（常驻，不随同步动作状态隐藏；最新一条是失败时也照常显示——请假等 OA 审批期间每天会重试） -->
                <template v-if="syncStates[weekKeyOf(group)].status !== 'running'">
                  <span v-if="syncStates[weekKeyOf(group)].oaSubmitted">已在OA提交</span>
                  <span v-else-if="syncStates[weekKeyOf(group)].deadlineOverdue" class="week-sync-error">
                    已过截止 {{ formatShortTime(syncStates[weekKeyOf(group)].deadline) }}
                  </span>
                  <span
                    v-else-if="syncStates[weekKeyOf(group)].needSubmit"
                    class="week-sync-urgent"
                    title="该周已结束，请尽快在 OA 提交工时"
                  >
                    待OA提交！
                    <template v-if="syncStates[weekKeyOf(group)].deadline">
                      截止 {{ formatShortTime(syncStates[weekKeyOf(group)].deadline) }}
                    </template>
                  </span>
                </template>
                <!-- 同步动作状态（完成后 15 秒自动隐藏） -->
                <template v-if="!weekActionHidden[weekKeyOf(group)]">
                  <template v-if="syncStates[weekKeyOf(group)].status === 'running'">
                    {{ syncStates[weekKeyOf(group)].step || '同步中' }}...
                  </template>
                  <template v-else-if="syncStates[weekKeyOf(group)].status === 'success'">
                    <span>
                      已同步OA
                      <template v-if="!syncStates[weekKeyOf(group)].needSubmit && syncStates[weekKeyOf(group)].deadline">
                        截止 {{ formatShortTime(syncStates[weekKeyOf(group)].deadline) }}
                      </template>
                    </span>
                  </template>
                  <template v-else>
                    <span class="week-sync-error" @click="handleSyncOa(group)" title="点击重试">
                      同步失败：{{ syncStates[weekKeyOf(group)].errorMsg || '未知原因' }}，点击重试
                    </span>
                  </template>
                </template>
              </span>
              <!-- 已在OA提交 / 已过截止：隐藏同步按钮，只保留状态文案说明原因 -->
              <button
                v-if="!syncStates[weekKeyOf(group)]?.oaSubmitted && !syncStates[weekKeyOf(group)]?.deadlineOverdue"
                class="week-sync-btn"
                :disabled="syncStates[weekKeyOf(group)]?.status === 'running'"
                @click="handleSyncOa(group)"
                title="把本周日报同步到 OA 工时日填报（只暂存待办，提交请在 OA 端人工完成）"
              >
                <svg
                  v-if="syncStates[weekKeyOf(group)]?.status !== 'running'"
                  xmlns="http://www.w3.org/2000/svg" fill="none" viewBox="0 0 24 24" stroke-width="2" stroke="currentColor"
                  style="width: 13px; height: 13px;"
                >
                  <path stroke-linecap="round" stroke-linejoin="round" d="M16.023 9.348h4.992v-.001M2.985 19.644v-4.992m0 0h4.992m-4.993 0l3.181 3.183a8.25 8.25 0 0013.803-3.7M4.031 9.865a8.25 8.25 0 0113.803-3.7l3.181 3.182m0-4.991v4.99" />
                </svg>
                <span v-else class="week-sync-spinner"></span>
                同步OA
              </button>
              <!-- 用户在 OA 提交后手动告知平台：标记后该周不再同步 -->
              <button
                v-if="!syncStates[weekKeyOf(group)]?.oaSubmitted"
                class="week-mark-btn"
                :disabled="syncStates[weekKeyOf(group)]?.status === 'running'"
                title="如果你已在 OA 系统提交该周周报，点击标记；标记后平台不再提供该周同步"
                @click="openMarkSubmitted(group)"
              >已在OA提交？标记</button>
            </template>
          </div>
        </div>

        <!-- Days in Week List -->
        <div class="week-days-list">
          <div 
            v-for="day in group.days" 
            :key="day.dateStr" 
            class="day-report-item" 
            :class="[day.type, { 'has-content': day.savedItems.length > 0, 'is-today': day.dateStr === todayDateStr }]"
          >
            <!-- Left Info Panel -->
            <div class="day-meta-info">
              <div class="day-date-label" style="display: flex; align-items: center; gap: 6px;">
                <span class="day-number" :style="{ color: day.dateStr === todayDateStr ? '#ef4444' : '' }">{{ day.dayLabel }}</span>
                <span class="day-weekday" :style="{ color: day.dateStr === todayDateStr ? '#ef4444' : '' }">{{ day.weekDayLabel }}</span>
                <span v-if="day.dateStr === todayDateStr" style="font-size: 10px; font-weight: 800; color: #ef4444; background-color: #fee2e2; padding: 1px 5px; border-radius: 4px; display: inline-block;">今天</span>
              </div>
              
              <!-- Badges -->
              <span class="status-badge" :class="day.type">
                {{ day.typeLabel }}
              </span>

              <!-- Attendance Badge (OA 每日抓取：上下班打卡时间，异常说明换行显示；请假天的请假信息由下方请假徽标渲染) -->
              <span
                v-if="day.attendance && day.attendance.dateType !== '休息日'"
                class="attendance-badge"
                :class="day.attendance.attendanceResult === '异常' ? 'abnormal' : 'normal'"
                :title="`打卡时间：${day.attendance.clockIn || '未打卡'} - ${day.attendance.clockOut || '未打卡'}`"
              >
                <span class="attendance-time-line">
                  <svg xmlns="http://www.w3.org/2000/svg" fill="none" viewBox="0 0 24 24" stroke-width="2.5" stroke="currentColor" style="width: 11px; height: 11px;">
                    <path stroke-linecap="round" stroke-linejoin="round" d="M12 6v6h4.5m4.5 0a9 9 0 11-18 0 9 9 0 0118 0z" />
                  </svg>
                  {{ (day.attendance.clockIn || '未打卡').slice(0, 5) }} - {{ (day.attendance.clockOut || '未打卡').slice(0, 5) }}
                </span>
                <span
                  v-if="!day.leave && day.attendance.attendanceStatus && day.attendance.attendanceStatus !== '正常出勤'"
                  class="attendance-status-line"
                >
                  {{ day.attendance.attendanceStatus }}
                </span>
              </span>

              <!-- 打卡时间缺失、或被记成缺勤的异常考勤提供重抓（迟到/早退类 OA 数据本身正确，重抓无意义） -->
              <button
                v-if="!day.leave && canRefetchAttendance(day.attendance)"
                class="attendance-refetch-btn"
                :disabled="attendanceRefetching[day.dateStr]"
                :title="attendanceRefetching[day.dateStr] ? '正在从 OA 重新抓取该日考勤…' : '从 OA 重新抓取该日考勤（请假刚审批通过时，点一下可马上识别）'"
                @click="refetchAttendance(day.dateStr)"
              >
                <span v-if="attendanceRefetching[day.dateStr]" class="week-sync-spinner" style="width: 10px; height: 10px; border-width: 1.5px;"></span>
                <svg v-else xmlns="http://www.w3.org/2000/svg" fill="none" viewBox="0 0 24 24" stroke-width="2.5" stroke="currentColor" style="width: 10px; height: 10px;">
                  <path stroke-linecap="round" stroke-linejoin="round" d="M16.023 9.348h4.992v-.001M2.985 19.644v-4.992m0 0h4.992m-4.993 0l3.181 3.183a8.25 8.25 0 0013.803-3.7M4.031 9.865a8.25 8.25 0 0113.803-3.7l3.181 3.182m0-4.991v4.99" />
                </svg>
                {{ attendanceRefetching[day.dateStr] ? '抓取中' : '重新获取' }}
              </button>

              <!-- Leave Badge (悬停显示事由，自定义气泡) -->
              <span
                v-if="day.leave"
                class="leave-badge"
                :data-tooltip="day.leave.reason ? `事由：${day.leave.reason}` : null"
              >
                <svg xmlns="http://www.w3.org/2000/svg" fill="none" viewBox="0 0 24 24" stroke-width="2.5" stroke="currentColor" style="width: 11px; height: 11px;">
                  <path stroke-linecap="round" stroke-linejoin="round" d="M6.75 3v2.25M17.25 3v2.25M3 18.75V7.5a2.25 2.25 0 012.25-2.25h13.5A2.25 2.25 0 0121 7.5v11.25m-18 0A2.25 2.25 0 005.25 21h13.5A2.25 2.25 0 0021 18.75m-18 0v-7.5A2.25 2.25 0 015.25 9h13.5A2.25 2.25 0 0121 11.25v7.5" />
                </svg>
                请假：{{ day.leave.leaveTypeName }} · {{ day.leave.periodName }}
              </span>
            </div>

            <!-- Center Items List Panel -->
            <div class="day-items-center-panel" style="flex: 1; display: flex; flex-direction: column; gap: 10px; justify-content: center;">
              <div v-if="day.savedItems.length === 0" style="color: var(--text-muted); font-size: 13px; font-style: italic; display: flex; align-items: center; height: 100%;">
                暂无日报记录，请点击右侧“编写日报”开始录入。
              </div>
              <div v-else style="display: flex; flex-direction: column; gap: 8px;">
                <div 
                  v-for="(item, idx) in day.savedItems" 
                  :key="item.id" 
                  style="display: flex; align-items: center; gap: 10px; font-size: 13.5px; line-height: 1.6; color: var(--text-main); flex-wrap: wrap;"
                >
                  <span style="font-weight: 700; color: var(--text-muted);">{{ idx + 1 }}、</span>
                  <span style="color: var(--text-main);">{{ item.content }}</span>
                  <span 
                    style="font-size: 12.5px; margin-left: 6px; font-weight: 600; padding: 2px 6px; border-radius: 4px; transition: all 0.2s;"
                    :style="{
                      backgroundColor: item.progress === 100 ? '#dcfce7' : '#dbeafe',
                      color: item.progress === 100 ? '#15803d' : '#1d4ed8'
                    }"
                  >
                    完成进度：{{ item.progress }}%
                  </span>
                  
                  <template v-if="item.associatedTodoId">
                    <span style="display: inline-flex; align-items: center; gap: 6px; padding: 2px 8px; background-color: #f8fafc; border: 1px solid #e2e8f0; border-radius: 6px; font-size: 12px; margin-left: 6px; vertical-align: middle;">
                      <svg xmlns="http://www.w3.org/2000/svg" fill="none" viewBox="0 0 24 24" stroke-width="2.5" stroke="currentColor" style="width: 12px; height: 12px; color: #64748b; flex-shrink: 0;">
                        <path stroke-linecap="round" stroke-linejoin="round" d="M13.19 8.688a4.5 4.5 0 011.242 7.244l-4.5 4.5a4.5 4.5 0 01-6.364-6.364l1.757-1.757m13.35-.622l1.757-1.757a4.5 4.5 0 00-6.364-6.364l-4.5 4.5a4.5 4.5 0 001.242 7.244" />
                      </svg>
                      <span style="color: #64748b; font-weight: 600; font-size: 11px;">关联待办</span>
                      <span 
                        class="todo-status-tag"
                        :class="(item.associatedTodoStatus || getTodoStatus(day.todos, item.associatedTodoId)) === 'done' ? 'done' : 'pending'"
                        style="font-weight: 700; font-size: 10px; padding: 1px 4px; border-radius: 3px;"
                      >
                        {{ (item.associatedTodoStatus || getTodoStatus(day.todos, item.associatedTodoId)) === 'done' ? '已完成' : '进行中' }}
                      </span>
                      <span 
                        style="color: #475569; font-weight: 500;"
                        :style="{ textDecoration: (item.associatedTodoStatus || getTodoStatus(day.todos, item.associatedTodoId)) === 'done' ? 'line-through' : 'none', opacity: (item.associatedTodoStatus || getTodoStatus(day.todos, item.associatedTodoId)) === 'done' ? 0.7 : 1 }"
                      >
                        {{ item.associatedTodoTitle || getTodoTitle(day.todos, item.associatedTodoId) }}
                        <span v-if="item.associatedTodoDateLabel" style="font-size: 10px; color: #94a3b8; font-weight: 600; text-decoration: none; display: inline-block; margin-left: 4px;">({{ item.associatedTodoDateLabel }})</span>
                      </span>
                    </span>
                  </template>
                </div>
              </div>
            </div>

            <!-- Right Actions Panel -->
            <div class="day-actions-panel" style="display: flex; align-items: center; gap: 8px; justify-content: flex-end; flex-shrink: 0; margin-left: auto;">
              <!-- Leave Button -->
              <button
                class="action-btn leave-action-btn"
                @click="openLeaveModal(day)"
                title="请假"
              >
                <svg xmlns="http://www.w3.org/2000/svg" fill="none" viewBox="0 0 24 24" stroke-width="2.5" stroke="currentColor">
                  <path stroke-linecap="round" stroke-linejoin="round" d="M6.75 3v2.25M17.25 3v2.25M3 18.75V7.5a2.25 2.25 0 012.25-2.25h13.5A2.25 2.25 0 0121 7.5v11.25m-18 0A2.25 2.25 0 005.25 21h13.5A2.25 2.25 0 0021 18.75m-18 0v-7.5A2.25 2.25 0 015.25 9h13.5A2.25 2.25 0 0121 11.25v7.5" />
                </svg>
              </button>

              <!-- Edit Button -->
              <button
                class="action-btn edit-action-btn"
                @click="openEditorModal(day)"
                title="编辑日报"
              >
                <svg xmlns="http://www.w3.org/2000/svg" fill="none" viewBox="0 0 24 24" stroke-width="2.5" stroke="currentColor">
                  <path stroke-linecap="round" stroke-linejoin="round" d="M16.862 4.487l1.687-1.688a1.875 1.875 0 112.652 2.652L6.83 20.04a4.5 4.5 0 01-1.897 1.13L6 18l.8-2.685a4.5 4.5 0 011.13-1.897l8.932-8.931zm0 0L19.5 7.125M18 14v4.75A2.25 2.25 0 0115.75 21H5.25A2.25 2.25 0 013 18.75V8.25A2.25 2.25 0 015.25 6H10" />
                </svg>
              </button>
              
              <!-- Copy Button -->
              <button 
                v-if="day.savedItems.length > 0"
                class="action-btn copy-action-btn" 
                @click="copyStructuredDayReport(day)"
                title="复制日报"
              >
                <svg xmlns="http://www.w3.org/2000/svg" fill="none" viewBox="0 0 24 24" stroke-width="2.5" stroke="currentColor">
                  <path stroke-linecap="round" stroke-linejoin="round" d="M15.666 3.888A2.25 2.25 0 0013.5 2.25h-3c-1.03 0-1.9.693-2.166 1.638m7.332 0c.055.194.084.4.084.612v0a.75.75 0 01-.75.75H9a.75.75 0 01-.75-.75v0c0-.212.03-.418.084-.612m7.332 0c.646.049 1.288.11 1.927.184 1.1.128 1.907 1.077 1.907 2.185V19.5a2.25 2.25 0 01-2.25 2.25H6.75A2.25 2.25 0 014.5 19.5V6.257c0-1.108.806-2.057 1.907-2.185a48.208 48.208 0 011.927-.184" />
                </svg>
              </button>

              <!-- Clear Button -->
              <button 
                v-if="day.savedItems.length > 0"
                class="action-btn delete-action-btn" 
                @click="confirmClearDayReport(day)"
                title="清除日报"
              >
                <svg xmlns="http://www.w3.org/2000/svg" fill="none" viewBox="0 0 24 24" stroke-width="2.5" stroke="currentColor">
                  <path stroke-linecap="round" stroke-linejoin="round" d="M14.74 9l-.346 9m-4.788 0L9.26 9m9.968-3.21c.342.052.682.107 1.022.166m-1.022-.165L18.16 19.673a2.25 2.25 0 01-2.244 2.077H8.084a2.25 2.25 0 01-2.244-2.077L4.772 5.79m14.456 0a48.108 48.108 0 00-3.478-.397m-12 .562c.34-.059.68-.114 1.022-.165m0 0a48.11 48.11 0 013.478-.397m7.5 0v-.916c0-1.18-.91-2.164-2.09-2.201a51.964 51.964 0 00-3.32 0c-1.18.037-2.09 1.022-2.09 2.201v.916m7.5 0a48.667 48.667 0 00-7.5 0" />
                </svg>
              </button>
            </div>
          </div>
        </div>
      </div>
    </div>

    <!-- Edit Daily Report Modal -->
    <div v-if="editorModal.isOpen" class="modal-overlay" @mousedown="mousedownTarget = $event.target" @click="mousedownTarget === $event.currentTarget && $event.target === $event.currentTarget && (editorModal.isOpen = false)">
      <div class="modal-content" style="max-width: 850px; width: 100%; padding: 24px; display: flex; flex-direction: column; overflow: visible;">
        <div class="modal-header-with-close" style="display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; flex-shrink: 0; border-bottom: 1px solid var(--border-light); padding-bottom: 12px;">
          <h3 style="margin: 0; font-size: 16px; font-weight: 700; color: var(--text-main);">
            编写日报 - {{ editorModal.dayLabel }} ({{ editorModal.weekDayLabel }})
          </h3>
          <button class="modal-close-icon-btn" @click="editorModal.isOpen = false" title="关闭弹窗" style="background: none; border: none; cursor: pointer; color: var(--text-muted); display: flex; align-items: center; justify-content: center; padding: 4px; border-radius: 50%;">
            <svg xmlns="http://www.w3.org/2000/svg" fill="none" viewBox="0 0 24 24" stroke-width="2.5" stroke="currentColor" style="width: 18px; height: 18px;">
              <path stroke-linecap="round" stroke-linejoin="round" d="M6 18L18 6M6 6l12 12" />
            </svg>
          </button>
        </div>

        <div class="modal-body" style="display: flex; flex-direction: column; gap: 14px; overflow: visible; padding-right: 6px; flex-grow: 1; margin-bottom: 20px;">
          <p style="font-size: 13px; color: var(--text-muted); margin: 0; line-height: 1.5;">
            请录入日报工作项，您可以为每项关联当天的日常待办事项：
          </p>

          <!-- 自动带入：当天完成的公司待办（后端已排除已关联的） -->
          <div v-if="remainingSuggestions.length > 0" class="suggest-bar">
            <span class="suggest-text">
              今天「公司待办」完成了 {{ remainingSuggestions.length }} 项，可一键带入
            </span>
            <button class="btn btn-secondary" style="height: 30px; padding: 0 12px; font-size: 12.5px;" @click="applySuggestions">
              带入日报
            </button>
          </div>

          <div style="display: flex; flex-direction: column; gap: 12px;">
            <div v-for="(item, idx) in editorModal.items" :key="item.id" style="display: flex; flex-direction: column; gap: 6px;">
              <div
                style="display: flex; align-items: center; gap: 10px; background-color: #f8fafc; padding: 12px; border: 1px solid var(--border-medium); border-radius: 8px;"
                :style="forbiddenHits(item.content).length ? 'border-color: #ef4444;' : ''"
              >
              <span style="font-size: 13px; font-weight: 700; color: var(--text-muted); min-width: 28px;">项{{ idx + 1 }}</span>

              <!-- Item Text Content -->
              <input
                type="text"
                v-model="item.content"
                class="form-control"
                placeholder="请输入工作内容描述..."
                style="flex: 1; font-size: 13px; height: 36px; border: 1.5px solid var(--border-medium); border-radius: 6px; padding: 0 10px;"
                :style="forbiddenHits(item.content).length ? 'border-color: #ef4444;' : ''"
              />

              <!-- Progress Percent Input -->
              <div style="display: flex; align-items: center; gap: 4px; flex-shrink: 0;">
                <input 
                  type="number" 
                  v-model.number="item.progress" 
                  min="0" 
                  max="100" 
                  class="form-control" 
                  placeholder="进度" 
                  style="width: 58px; font-size: 13px; height: 36px; border: 1.5px solid var(--border-medium); border-radius: 6px; padding: 0 8px; text-align: center;"
                />
                <span style="font-size: 13px; color: var(--text-muted); font-weight: 600;">%</span>
              </div>

              <!-- Associated Todo Selector & Cancellation Button (Custom Select) -->
              <div style="display: flex; align-items: center; gap: 6px; position: relative;">
                <div class="custom-select-container" style="position: relative; width: 220px;">
                  <div 
                    class="form-control beautiful-select-trigger" 
                    @click.stop="toggleTodoDropdown(item.id)"
                    :class="{ 'is-active': openDropdownItemId === item.id }"
                    style="display: flex; align-items: center; justify-content: space-between; cursor: pointer; padding: 0 10px; border: 1.5px solid var(--border-medium); border-radius: 6px; background: #fff; transition: all var(--transition-fast); height: 36px; user-select: none;"
                  >
                    <div style="display: flex; align-items: center; gap: 6px; min-width: 0; flex: 1; padding-right: 4px;">
                      <span 
                        v-if="item.associatedTodoId"
                        class="todo-status-tag"
                        :class="getTodoStatus(editorModal.availableTodos, item.associatedTodoId)"
                        style="flex-shrink: 0;"
                      >
                        {{ getTodoStatusLabel(editorModal.availableTodos, item.associatedTodoId) }}
                      </span>
                      <span 
                        style="font-size: 13px; font-weight: 500; white-space: nowrap; overflow: hidden; text-overflow: ellipsis;"
                        :style="{ color: item.associatedTodoId ? 'var(--text-main)' : 'var(--text-muted)' }"
                      >
                        {{ item.associatedTodoId ? getTodoTitle(editorModal.availableTodos, item.associatedTodoId) : '请选择关联待办' }}
                      </span>
                    </div>
                    
                    <div style="display: flex; align-items: center; gap: 4px; flex-shrink: 0;">
                      <!-- Unlink Button inside the trigger -->
                      <button 
                        v-if="item.associatedTodoId !== null"
                        type="button"
                        @click.stop="item.associatedTodoId = null" 
                        title="取消关联"
                        style="color: var(--text-muted); background: none; border: none; cursor: pointer; padding: 2px; display: flex; align-items: center; justify-content: center; border-radius: 50%; transition: all 0.15s;"
                        onmouseover="this.style.color='#ef4444'; this.style.backgroundColor='#fee2e2';"
                        onmouseout="this.style.color='var(--text-muted)'; this.style.backgroundColor='transparent';"
                      >
                        <svg xmlns="http://www.w3.org/2000/svg" fill="none" viewBox="0 0 24 24" stroke-width="2.5" stroke="currentColor" style="width: 13px; height: 13px;">
                          <path stroke-linecap="round" stroke-linejoin="round" d="M6 18L18 6M6 6l12 12" />
                        </svg>
                      </button>

                      <svg 
                        xmlns="http://www.w3.org/2000/svg" 
                        fill="none" 
                        viewBox="0 0 24 24" 
                        stroke-width="2.2" 
                        stroke="currentColor" 
                        style="width: 14px; height: 14px; transition: transform 0.2s; color: var(--text-muted);"
                        :style="{ transform: openDropdownItemId === item.id ? 'rotate(180deg)' : 'rotate(0deg)' }"
                      >
                        <path stroke-linecap="round" stroke-linejoin="round" d="M19.5 8.25l-7.5 7.5-7.5-7.5" />
                      </svg>
                    </div>
                  </div>
                  
                  <!-- Dropdown overlay list -->
                  <div 
                    v-if="openDropdownItemId === item.id" 
                    class="custom-dropdown-list"
                    style="position: absolute; top: calc(100% + 6px); left: 0; right: 0; background: rgba(255, 255, 255, 0.98); border: 1px solid rgba(0, 0, 0, 0.08); border-radius: var(--radius-md); box-shadow: 0 10px 25px -5px rgba(0, 0, 0, 0.1), 0 8px 10px -6px rgba(0, 0, 0, 0.05); z-index: 999; padding: 6px; backdrop-filter: blur(12px); display: flex; flex-direction: column; gap: 4px; max-height: 220px; overflow-y: auto;"
                  >
                    <!-- placeholder option -->
                    <div 
                      @click="selectTodoForItem(item, null)"
                      class="custom-dropdown-item"
                      style="display: flex; align-items: center; justify-content: space-between; padding: 8px 10px; border-radius: 6px; cursor: pointer; transition: all 0.15s ease;"
                      :class="{ 'is-selected': item.associatedTodoId === null }"
                    >
                      <span style="font-size: 13px; color: var(--text-muted);">请选择关联待办</span>
                      <svg 
                        v-if="item.associatedTodoId === null"
                        xmlns="http://www.w3.org/2000/svg" 
                        fill="none" 
                        viewBox="0 0 24 24" 
                        stroke-width="2.5" 
                        stroke="var(--primary)" 
                        style="width: 14px; height: 14px;"
                      >
                        <path stroke-linecap="round" stroke-linejoin="round" d="M4.5 12.75l6 6 9-13.5" />
                      </svg>
                    </div>

                    <!-- Empty state if no todos -->
                    <div v-if="groupedAvailableTodos.length === 0" style="padding: 12px; text-align: center; font-size: 12.5px; color: var(--text-muted);">
                      当天没有待办记录
                    </div>

                    <!-- Grouped categories with available options -->
                    <template v-else v-for="group in groupedAvailableTodos" :key="group.categoryId">
                      <!-- Category Header -->
                      <div style="padding: 6px 10px 4px 10px; font-size: 11px; font-weight: 700; color: var(--text-muted); display: flex; align-items: center; gap: 6px; border-bottom: 1px solid var(--border-light); margin-top: 4px; padding-bottom: 4px;">
                        <span style="display: inline-block; width: 6px; height: 6px; border-radius: 50%;" :style="{ backgroundColor: group.categoryColor }"></span>
                        <span>{{ group.categoryName }}</span>
                      </div>

                      <!-- Todos in this category -->
                      <div 
                        v-for="todo in group.todos" 
                        :key="todo.id"
                        @click="selectTodoForItem(item, todo.id)"
                        class="custom-dropdown-item"
                        style="display: flex; align-items: center; justify-content: space-between; padding: 8px 10px 8px 18px; border-radius: 6px; cursor: pointer; transition: all 0.15s ease;"
                        :class="{ 'is-selected': item.associatedTodoId === todo.id }"
                      >
                        <div style="display: flex; align-items: center; gap: 8px; min-width: 0; flex: 1;">
                          <span class="todo-status-tag" :class="todo.status" style="flex-shrink: 0;">
                            {{ todo.status === 'done' ? '已完成' : '进行中' }}
                          </span>
                          <span style="font-size: 13px; color: var(--text-main); white-space: nowrap; overflow: hidden; text-overflow: ellipsis;" :title="todo.title">
                            {{ todo.title }}
                          </span>
                        </div>
                        <svg 
                          v-if="item.associatedTodoId === todo.id"
                          xmlns="http://www.w3.org/2000/svg" 
                          fill="none" 
                          viewBox="0 0 24 24" 
                          stroke-width="2.5" 
                          stroke="var(--primary)" 
                          style="width: 14px; height: 14px; flex-shrink: 0;"
                        >
                          <path stroke-linecap="round" stroke-linejoin="round" d="M4.5 12.75l6 6 9-13.5" />
                        </svg>
                      </div>
                    </template>
                  </div>
                </div>
              </div>

              <!-- Delete Button -->
              <button 
                class="btn-text-action" 
                @click="removeEditorItem(idx)" 
                title="删除此项"
                style="color: #ef4444; background: none; border: none; cursor: pointer; padding: 4px; display: flex; align-items: center; justify-content: center; border-radius: 4px;"
                :disabled="editorModal.items.length === 1"
              >
                <svg xmlns="http://www.w3.org/2000/svg" fill="none" viewBox="0 0 24 24" stroke-width="2" stroke="currentColor" style="width: 16px; height: 16px;">
                  <path stroke-linecap="round" stroke-linejoin="round" d="M14.74 9l-.346 9m-4.788 0L9.26 9m9.968-3.21c.342.052.682.107 1.022.166m-1.022-.165L18.16 19.673a2.25 2.25 0 01-2.244 2.077H8.084a2.25 2.25 0 01-2.244-2.077L4.772 5.79m14.456 0a48.108 48.108 0 00-3.478-.397m-12 .562c.34-.059.68-.114 1.022-.165m0 0a48.11 48.11 0 013.478-.397m7.5 0v-.916c0-1.18-.91-2.164-2.09-2.201a51.964 51.964 0 00-3.32 0c-1.18.037-2.09 1.022-2.09 2.201v.916m7.5 0a48.667 48.667 0 00-7.5 0" />
                </svg>
              </button>
              </div>

              <!-- 禁用词提示 + AI 改写入口 -->
              <div v-if="forbiddenHits(item.content).length" style="display: flex; align-items: center; gap: 8px; padding: 0 4px;">
                <span style="font-size: 12px; color: #dc2626; font-weight: 600;">⚠ 包含禁用词：{{ forbiddenHits(item.content).join('、') }}</span>
                <button
                  class="btn btn-secondary"
                  style="height: 24px; font-size: 11px; padding: 0 8px; display: flex; align-items: center; gap: 3px;"
                  :disabled="rewriteState.loading && rewriteState.itemId === item.id"
                  @click="openRewrite(item)"
                >{{ rewriteState.loading && rewriteState.itemId === item.id ? '✨ 改写中…' : '✨ AI 改写' }}</button>
              </div>

              <!-- AI 改写结果面板 -->
              <div v-if="rewriteState.itemId === item.id" style="background-color: #fffbeb; border: 1px solid #fcd34d; border-radius: 8px; padding: 10px 12px; display: flex; flex-direction: column; gap: 8px;">
                <div style="font-size: 12px; color: #92400e; font-weight: 700;">AI 改写建议（只换说法不换事实，可微调后采用）：</div>
                <textarea v-model="rewriteState.result" rows="2" class="form-control" style="font-size: 13px; border: 1.5px solid #fcd34d; border-radius: 6px; resize: vertical; line-height: 1.6; padding: 8px 10px;"></textarea>
                <div v-if="rewriteState.result && rewriteStillForbidden" style="font-size: 11.5px; color: #dc2626;">改写结果仍包含禁用词：{{ forbiddenHits(rewriteState.result).join('、') }}，可点击重试</div>
                <div style="display: flex; gap: 8px; justify-content: flex-end;">
                  <button class="btn btn-secondary" style="height: 26px; font-size: 12px; padding: 0 10px;" @click="closeRewrite">放弃</button>
                  <button class="btn btn-secondary" style="height: 26px; font-size: 12px; padding: 0 10px;" :disabled="rewriteState.loading" @click="doRewrite(item)">重试</button>
                  <button class="btn btn-primary" style="height: 26px; font-size: 12px; padding: 0 10px;" :disabled="!rewriteState.result.trim() || rewriteStillForbidden" @click="applyRewrite(item)">采用</button>
                </div>
              </div>
            </div>
            
            <button 
              class="btn btn-secondary" 
              @click="addEditorItem" 
              style="display: flex; align-items: center; justify-content: center; gap: 6px; border-style: dashed; border-width: 1.5px; border-color: var(--primary); color: var(--primary); height: 38px; width: 100%; font-weight: 700; border-radius: 8px; cursor: pointer; background: none;"
            >
              <svg xmlns="http://www.w3.org/2000/svg" fill="none" viewBox="0 0 24 24" stroke-width="2" stroke="currentColor" style="width: 16px; height: 16px;">
                <path stroke-linecap="round" stroke-linejoin="round" d="M12 4.5v15m7.5-7.5h-15" />
              </svg>
              <span>添加日报项</span>
            </button>
          </div>
        </div>

        <div class="modal-actions" style="display: flex; justify-content: flex-end; gap: 10px; flex-shrink: 0; padding-top: 12px; border-top: 1px solid var(--border-light);">
          <button class="btn btn-secondary" @click="editorModal.isOpen = false">取消</button>
          <button class="btn btn-primary" @click="saveDailyReportItems">保存</button>
        </div>
      </div>
    </div>

    <!-- Leave Modal -->
    <div v-if="leaveModal.isOpen" class="modal-overlay" style="position: fixed; top: 0; left: 0; right: 0; bottom: 0; background: rgba(15, 23, 42, 0.4); backdrop-filter: blur(4px); display: flex; align-items: center; justify-content: center; z-index: 2100;">
      <div class="modal-content" style="max-width: 460px; padding: 24px; display: flex; flex-direction: column; gap: 16px; border-radius: var(--radius-lg); background: #fff; box-shadow: var(--shadow-xl); border: 1px solid var(--border-light);">
        <div class="modal-header-with-close" style="display: flex; justify-content: space-between; align-items: center; border-bottom: 1px solid var(--border-light); padding-bottom: 12px;">
          <h3 style="margin: 0; font-size: 16px; font-weight: 700; color: var(--text-main);">请假记录 - {{ leaveModal.dayLabel }}</h3>
          <button class="modal-close-icon-btn" @click="leaveModal.isOpen = false" title="关闭弹窗" style="background: none; border: none; cursor: pointer; color: var(--text-muted); display: flex; align-items: center; justify-content: center; padding: 4px; border-radius: 50%;">
            <svg xmlns="http://www.w3.org/2000/svg" fill="none" viewBox="0 0 24 24" stroke-width="2.5" stroke="currentColor" style="width: 18px; height: 18px;">
              <path stroke-linecap="round" stroke-linejoin="round" d="M6 18L18 6M6 6l12 12" />
            </svg>
          </button>
        </div>

        <div style="display: flex; flex-direction: column; gap: 12px;">
          <div style="display: flex; flex-direction: column; gap: 6px;">
            <label style="font-size: 13px; font-weight: 600; color: var(--text-main);">请假类型</label>
            <div class="custom-select-container" style="position: relative; width: 100%;">
              <div
                class="form-control beautiful-select-trigger"
                @click.stop="isLeaveTypeDropdownOpen = !isLeaveTypeDropdownOpen"
                :class="{ 'is-active': isLeaveTypeDropdownOpen }"
                style="display: flex; align-items: center; justify-content: space-between; cursor: pointer; padding: 0 10px; border: 1.5px solid var(--border-medium); border-radius: 6px; background: #fff; transition: all var(--transition-fast); height: 36px; user-select: none;"
              >
                <span
                  style="font-size: 13px; font-weight: 500; white-space: nowrap; overflow: hidden; text-overflow: ellipsis;"
                  :style="{ color: leaveModal.leaveType ? 'var(--text-main)' : 'var(--text-muted)' }"
                >{{ leaveTypeLabel }}</span>
                <svg
                  xmlns="http://www.w3.org/2000/svg"
                  fill="none"
                  viewBox="0 0 24 24"
                  stroke-width="2.2"
                  stroke="currentColor"
                  style="width: 14px; height: 14px; transition: transform 0.2s; color: var(--text-muted); flex-shrink: 0;"
                  :style="{ transform: isLeaveTypeDropdownOpen ? 'rotate(180deg)' : 'rotate(0deg)' }"
                >
                  <path stroke-linecap="round" stroke-linejoin="round" d="M19.5 8.25l-7.5 7.5-7.5-7.5" />
                </svg>
              </div>
              <div
                v-if="isLeaveTypeDropdownOpen"
                class="custom-dropdown-list"
                style="position: absolute; top: calc(100% + 6px); left: 0; right: 0; background: rgba(255, 255, 255, 0.98); border: 1px solid rgba(0, 0, 0, 0.08); border-radius: var(--radius-md); box-shadow: 0 10px 25px -5px rgba(0, 0, 0, 0.1), 0 8px 10px -6px rgba(0, 0, 0, 0.05); z-index: 999; padding: 6px; backdrop-filter: blur(12px); display: flex; flex-direction: column; gap: 4px;"
              >
                <div
                  v-for="opt in LEAVE_TYPE_OPTIONS"
                  :key="opt.value"
                  @click="selectLeaveType(opt.value)"
                  class="custom-dropdown-item"
                  :class="{ 'is-selected': leaveModal.leaveType === opt.value }"
                  style="display: flex; align-items: center; justify-content: space-between; padding: 8px 10px; border-radius: 6px; cursor: pointer; transition: all 0.15s ease;"
                >
                  <span style="font-size: 13px; font-weight: 500; color: var(--text-main);">{{ opt.label }}</span>
                  <svg
                    v-if="leaveModal.leaveType === opt.value"
                    xmlns="http://www.w3.org/2000/svg"
                    fill="none"
                    viewBox="0 0 24 24"
                    stroke-width="2.5"
                    stroke="var(--primary)"
                    style="width: 14px; height: 14px; flex-shrink: 0;"
                  >
                    <path stroke-linecap="round" stroke-linejoin="round" d="M4.5 12.75l6 6 9-13.5" />
                  </svg>
                </div>
              </div>
            </div>
          </div>

          <div style="display: flex; flex-direction: column; gap: 6px;">
            <label style="font-size: 13px; font-weight: 600; color: var(--text-main);">请假时段</label>
            <div class="custom-select-container" style="position: relative; width: 100%;">
              <div
                class="form-control beautiful-select-trigger"
                @click.stop="isLeavePeriodDropdownOpen = !isLeavePeriodDropdownOpen"
                :class="{ 'is-active': isLeavePeriodDropdownOpen }"
                style="display: flex; align-items: center; justify-content: space-between; cursor: pointer; padding: 0 10px; border: 1.5px solid var(--border-medium); border-radius: 6px; background: #fff; transition: all var(--transition-fast); height: 36px; user-select: none;"
              >
                <span style="font-size: 13px; font-weight: 500; color: var(--text-main); white-space: nowrap; overflow: hidden; text-overflow: ellipsis;">{{ leavePeriodLabel }}</span>
                <svg
                  xmlns="http://www.w3.org/2000/svg"
                  fill="none"
                  viewBox="0 0 24 24"
                  stroke-width="2.2"
                  stroke="currentColor"
                  style="width: 14px; height: 14px; transition: transform 0.2s; color: var(--text-muted); flex-shrink: 0;"
                  :style="{ transform: isLeavePeriodDropdownOpen ? 'rotate(180deg)' : 'rotate(0deg)' }"
                >
                  <path stroke-linecap="round" stroke-linejoin="round" d="M19.5 8.25l-7.5 7.5-7.5-7.5" />
                </svg>
              </div>
              <div
                v-if="isLeavePeriodDropdownOpen"
                class="custom-dropdown-list"
                style="position: absolute; top: calc(100% + 6px); left: 0; right: 0; background: rgba(255, 255, 255, 0.98); border: 1px solid rgba(0, 0, 0, 0.08); border-radius: var(--radius-md); box-shadow: 0 10px 25px -5px rgba(0, 0, 0, 0.1), 0 8px 10px -6px rgba(0, 0, 0, 0.05); z-index: 999; padding: 6px; backdrop-filter: blur(12px); display: flex; flex-direction: column; gap: 4px;"
              >
                <div
                  v-for="opt in LEAVE_PERIOD_OPTIONS"
                  :key="opt.value"
                  @click="selectLeavePeriod(opt.value)"
                  class="custom-dropdown-item"
                  :class="{ 'is-selected': leaveModal.period === opt.value }"
                  style="display: flex; align-items: center; justify-content: space-between; padding: 8px 10px; border-radius: 6px; cursor: pointer; transition: all 0.15s ease;"
                >
                  <span style="font-size: 13px; font-weight: 500; color: var(--text-main);">{{ opt.label }}</span>
                  <svg
                    v-if="leaveModal.period === opt.value"
                    xmlns="http://www.w3.org/2000/svg"
                    fill="none"
                    viewBox="0 0 24 24"
                    stroke-width="2.5"
                    stroke="var(--primary)"
                    style="width: 14px; height: 14px; flex-shrink: 0;"
                  >
                    <path stroke-linecap="round" stroke-linejoin="round" d="M4.5 12.75l6 6 9-13.5" />
                  </svg>
                </div>
              </div>
            </div>
          </div>

          <div style="display: flex; flex-direction: column; gap: 6px;">
            <label style="font-size: 13px; font-weight: 600; color: var(--text-main);">请假事由<span style="font-weight: 400; color: var(--text-muted);">（选填）</span></label>
            <textarea v-model="leaveModal.reason" class="form-control" rows="3" maxlength="500" placeholder="请输入请假事由..." style="font-size: 13px; border: 1.5px solid var(--border-medium); border-radius: 6px; padding: 8px 10px; resize: vertical;"></textarea>
          </div>
        </div>

        <div style="display: flex; justify-content: flex-end; gap: 10px; margin-top: 8px;">
          <button v-if="leaveModal.hasLeave" class="btn btn-secondary" style="color: #ef4444;" @click="deleteLeave">取消请假</button>
          <button class="btn btn-secondary" @click="leaveModal.isOpen = false">关闭</button>
          <button class="btn btn-primary" @click="saveLeave">保存</button>
        </div>
      </div>
    </div>

    <!-- Confirm Clear Daily Report Modal -->
    <div v-if="confirmModal.isOpen" class="modal-overlay" style="position: fixed; top: 0; left: 0; right: 0; bottom: 0; background: rgba(15, 23, 42, 0.4); backdrop-filter: blur(4px); display: flex; align-items: center; justify-content: center; z-index: 2100;">
      <div class="modal-content" style="max-width: 420px; padding: 24px; display: flex; flex-direction: column; gap: 16px; border-radius: var(--radius-lg); background: #fff; box-shadow: var(--shadow-xl); border: 1px solid var(--border-light);">
        <div style="display: flex; align-items: center; gap: 12px; color: #ef4444;">
          <svg xmlns="http://www.w3.org/2000/svg" fill="none" viewBox="0 0 24 24" stroke-width="2.5" stroke="currentColor" style="width: 24px; height: 24px;">
            <path stroke-linecap="round" stroke-linejoin="round" d="M12 9v3.75m-9.303 3.376c-.866 1.5.217 3.374 1.948 3.374h14.71c1.73 0 2.813-1.874 1.948-3.374L13.949 3.378c-.866-1.5-3.032-1.5-3.898 0L2.697 16.126zM12 15.75h.007v.008H12v-.008z" />
          </svg>
          <h3 style="margin: 0; font-size: 16px; font-weight: 800; color: #ef4444;">清除确认</h3>
        </div>
        
        <p style="font-size: 13.5px; color: var(--text-muted); margin: 0; line-height: 1.5;">
          您确定要清除 <strong>{{ confirmModal.dayLabel }}</strong> 的工作日报吗？清除后内容将无法恢复。
        </p>
        
        <div style="display: flex; justify-content: flex-end; gap: 10px; margin-top: 8px;">
          <button class="btn btn-secondary" @click="confirmModal.isOpen = false">取消</button>
          <button class="btn btn-primary" style="background-color: #ef4444; border-color: #ef4444;" @click="clearDailyReport">确认清除</button>
        </div>
      </div>
    </div>

    <!-- 标记已在 OA 提交确认 -->
    <div v-if="markSubmittedModal.isOpen" class="modal-overlay" style="position: fixed; top: 0; left: 0; right: 0; bottom: 0; background: rgba(15, 23, 42, 0.4); backdrop-filter: blur(4px); display: flex; align-items: center; justify-content: center; z-index: 2100;">
      <div class="modal-content" style="max-width: 420px; padding: 24px; display: flex; flex-direction: column; gap: 16px; border-radius: var(--radius-lg); background: #fff; box-shadow: var(--shadow-xl); border: 1px solid var(--border-light);">
        <div style="display: flex; align-items: center; gap: 12px; color: var(--primary);">
          <svg xmlns="http://www.w3.org/2000/svg" fill="none" viewBox="0 0 24 24" stroke-width="2.5" stroke="currentColor" style="width: 24px; height: 24px;">
            <path stroke-linecap="round" stroke-linejoin="round" d="M9 12.75L11.25 15 15 9.75M21 12a9 9 0 11-18 0 9 9 0 0118 0z" />
          </svg>
          <h3 style="margin: 0; font-size: 16px; font-weight: 800; color: var(--text-main);">标记已在 OA 提交</h3>
        </div>

        <p style="font-size: 13.5px; color: var(--text-muted); margin: 0; line-height: 1.6;">
          确认你已在 OA 系统提交该周周报？标记后平台将<strong>不再提供该周的 OA 同步</strong>。
          <br />若后续在 OA 撤回重报，请直接在 OA 端修改（平台不会恢复同步入口）。
        </p>

        <div style="display: flex; justify-content: flex-end; gap: 10px; margin-top: 8px;">
          <button class="btn btn-secondary" @click="markSubmittedModal.isOpen = false">取消</button>
          <button class="btn btn-primary" @click="confirmMarkSubmitted">确认标记</button>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, computed, onMounted, onBeforeUnmount, watch, nextTick } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { useTodoStore } from '@/stores/todo'
import request from '@/api/request'
import type { ApiResult } from '@/api/types'
import { triggerOaSync, getOaSyncStatus, OA_SYNC_STATUS, type OaSyncLog } from '@/api/oa'

const route = useRoute()
const router = useRouter()
const authStore = useAuthStore()
const todoStore = useTodoStore()

const currentMonthStr = ref(new Date().toISOString().substring(0, 7))
const selectedMonth = ref(route.params.month as string || currentMonthStr.value)

const getTodayDateStr = () => {
  const d = new Date()
  const y = d.getFullYear()
  const m = String(d.getMonth() + 1).padStart(2, '0')
  const r = String(d.getDate()).padStart(2, '0')
  return `${y}-${m}-${r}`
}
const todayDateStr = ref(getTodayDateStr())

const hasToday = (group: WeekGroup) => {
  return group.days.some(d => d.dateStr === todayDateStr.value)
}

const scrollToTodayWeek = () => {
  nextTick(() => {
    const todayElement = document.querySelector('.day-report-item.is-today')
    if (todayElement) {
      todayElement.scrollIntoView({ behavior: 'smooth', block: 'center' })
    } else {
      const todayWeekCard = document.querySelector('.week-card-box.has-today')
      if (todayWeekCard) {
        todayWeekCard.scrollIntoView({ behavior: 'smooth', block: 'center' })
      }
    }
  })
}

// Filter settings
const filterSettings = reactive({
  hideOffDays: true // Defaults to hiding weekends and holidays
})

// 法定节假日/补班数据：走后端 /api/holidays/{year}（timor API 按年拉取缓存），
// 以下硬编码仅作接口失败时的兜底
const FALLBACK_HOLIDAYS = new Set([
  // 2026
  '2026-01-01',
  '2026-01-28', '2026-01-29', '2026-01-30', '2026-01-31', '2026-02-01', '2026-02-02', '2026-02-03', '2026-02-04',
  '2026-04-04', '2026-04-05', '2026-04-06',
  '2026-05-01', '2026-05-02', '2026-05-03', '2026-05-04', '2026-05-05',
  '2026-06-19', '2026-06-20', '2026-06-21',
  '2026-10-01', '2026-10-02', '2026-10-03', '2026-10-04', '2026-10-05', '2026-10-06', '2026-10-07', '2026-10-08',
  // 2025
  '2025-01-01',
  '2025-01-28', '2025-01-29', '2025-01-30', '2025-01-31', '2025-02-01', '2025-02-02', '2025-02-03', '2025-02-04',
  '2025-04-04', '2025-04-05', '2025-04-06',
  '2025-05-01', '2025-05-02', '2025-05-03', '2025-05-04', '2025-05-05',
  '2025-05-31', '2025-06-01', '2025-06-02',
  '2025-10-01', '2025-10-02', '2025-10-03', '2025-10-04', '2025-10-05', '2025-10-06', '2025-10-07', '2025-10-08'
])

const FALLBACK_MAKEUPS = new Set([
  '2025-01-26', '2025-02-08', '2025-04-27', '2025-05-10', '2025-09-28', '2025-10-11',
  '2026-01-25', '2026-02-08', '2026-04-26', '2026-05-09', '2026-09-20', '2026-10-10'
])

/** 当前生效的节假日/补班数据（初始为兜底，接口成功后替换为当年真实数据） */
const holidayDates = ref<Set<string>>(FALLBACK_HOLIDAYS)
const makeupDates = ref<Set<string>>(FALLBACK_MAKEUPS)
/** API 名称映射（如 2026-09-25 → 中秋节），用于日期标签展示 */
const holidayNames = ref<Record<string, string>>({})

/** 按年拉取节假日数据（失败保留兜底） */
const fetchHolidays = async (year: string | number) => {
  try {
    const res = await request.get<any, ApiResult<any>>(`/api/holidays/${year}`)
    if (res?.code === 200 && Array.isArray(res.data) && res.data.length > 0) {
      const holidays = new Set<string>()
      const makeups = new Set<string>()
      const names: Record<string, string> = {}
      res.data.forEach((item: any) => {
        if (item.type === 1) {
          holidays.add(item.date)
        } else if (item.type === 2) {
          makeups.add(item.date)
        }
        if (item.name && item.name !== '法定节假日' && item.name !== '补班日') {
          names[item.date] = item.name
        }
      })
      holidayDates.value = holidays
      makeupDates.value = makeups
      holidayNames.value = names
    }
  } catch {
    // 接口失败保留兜底数据
  }
}

interface DailyReportItem {
  id: string
  content: string
  progress: number
  associatedTodoId: number | null
  associatedTodoTitle?: string
  associatedTodoStatus?: string
  associatedTodoDateLabel?: string
}

interface DayItem {
  dateStr: string
  dayLabel: string
  weekDayLabel: string
  type: 'workday' | 'weekend' | 'holiday' | 'makeup'
  typeLabel: string
  todos: any[]
  savedItems: DailyReportItem[]
  leave?: any
  attendance?: any
}

// 请假类型/时段数字码与后端 LeaveType/LeavePeriod 枚举保持一致
const LEAVE_TYPE_OPTIONS = [
  { value: 1, label: '病假' },
  { value: 2, label: '年假' },
  { value: 3, label: '事假' },
  { value: 4, label: '育儿假' }
]
const LEAVE_PERIOD_OPTIONS = [
  { value: 1, label: '全天' },
  { value: 2, label: '上午' },
  { value: 3, label: '下午' }
]

interface WeekGroup {
  weekNum: number
  weekRangeLabel: string
  days: DayItem[]
}

const formattedMonthLabel = computed(() => {
  const [y, m] = selectedMonth.value.split('-')
  return `${y} 年 ${parseInt(m)} 月`
})

const selectedYear = computed(() => selectedMonth.value.split('-')[0])

// 年份变化时拉取当年节假日/补班数据（首次进入页面即拉取）
watch(selectedYear, (y) => { fetchHolidays(y) }, { immediate: true })
const selectedMonthNum = computed(() => parseInt(selectedMonth.value.split('-')[1]))

const toChineseNumeral = (num: number): string => {
  const chineseNumerals = ['零', '一', '二', '三', '四', '五', '六', '七', '八', '九', '十']
  if (num <= 10) return chineseNumerals[num]
  if (num < 20) return '十' + (num % 10 === 0 ? '' : chineseNumerals[num % 10])
  return String(num)
}

const getDateType = (dateStr: string): { type: 'workday' | 'weekend' | 'holiday' | 'makeup', label: string } => {
  if (makeupDates.value.has(dateStr)) {
    const name = holidayNames.value[dateStr]
    return { type: 'makeup', label: name ? `${name}（补班）` : '补班工作日' }
  }
  if (holidayDates.value.has(dateStr)) {
    const name = holidayNames.value[dateStr]
    return { type: 'holiday', label: name || '法定节假日' }
  }
  const day = new Date(dateStr).getDay()
  if (day === 0 || day === 6) {
    return { type: 'weekend', label: '周末双休' }
  }
  return { type: 'workday', label: '日常工作日' }
}

const shiftMonth = (offset: number) => {
  const [year, month] = selectedMonth.value.split('-').map(Number)
  const d = new Date(year, month - 1 + offset, 1)
  const y = d.getFullYear()
  const m = String(d.getMonth() + 1).padStart(2, '0')
  const targetMonth = `${y}-${m}`
  
  if (offset > 0 && targetMonth > currentMonthStr.value) {
    return
  }
  selectedMonth.value = targetMonth
  router.push(`/daily-report/${targetMonth}`)
}

// Keep track of route changes
watch(() => route.params.month, (newMonth) => {
  if (newMonth) {
    selectedMonth.value = newMonth as string
  }
})

const refreshTrigger = ref(0)

const editorModal = reactive({
  isOpen: false,
  dateStr: '',
  dayLabel: '',
  weekDayLabel: '',
  availableTodos: [] as any[],
  items: [] as DailyReportItem[],
  // 自动带入建议：当天完成的「公司待办」，后端已排除已关联的
  suggestions: [] as SuggestItem[]
})

/** 后端返回的日报自动带入建议 */
interface SuggestItem {
  todoId: number
  content: string
  progress: number
  priority?: string
}

const mousedownTarget = ref<any>(null)

const openDropdownItemId = ref<string | null>(null)

const toggleTodoDropdown = (itemId: string) => {
  if (openDropdownItemId.value === itemId) {
    openDropdownItemId.value = null
  } else {
    openDropdownItemId.value = itemId
  }
}

const selectTodoForItem = (item: DailyReportItem, todoId: number | null) => {
  item.associatedTodoId = todoId
  openDropdownItemId.value = null
  
  // If a todo is selected, and the item content is empty, autofill the todo's title
  if (todoId !== null && item.content.trim() === '') {
    const todoTitle = getTodoTitle(editorModal.availableTodos, todoId)
    if (todoTitle) {
      item.content = todoTitle
    }
  }
}

const closeAllDropdowns = () => {
  openDropdownItemId.value = null
  isLeaveTypeDropdownOpen.value = false
  isLeavePeriodDropdownOpen.value = false
}

const reportsMap = ref<Record<string, any>>({})
const leavesMap = ref<Record<string, any>>({})
/** 当月考勤统计（迟到次数/请假天数/加班时长） */
const monthSummary = ref<{ lateCount: number; leaveDays: number; overtimeHours: number } | null>(null)
/** 当月全量考勤（key=日期YYYY-MM-DD，含未写日报的天） */
const attendanceMap = ref<Record<string, any>>({})
const isLoadingReports = ref(false)

// ===================== 异常考勤单日重抓 =====================
const attendanceRefetching = reactive<Record<string, boolean>>({})

/**
 * 哪些异常考勤提供「重新获取」：打卡时间缺失，或被记成缺勤。
 * 请假审批通过前 OA 先把那天记成缺勤，审批后点一下即可马上识别并同步；
 * 迟到/早退类 OA 数据本身正确，重抓无意义，不提供。
 */
const canRefetchAttendance = (attendance: any) =>
  !!attendance && attendance.attendanceResult === '异常' &&
  (!attendance.clockIn || !attendance.clockOut || String(attendance.attendanceStatus || '').includes('缺勤'))

const refetchAttendance = async (dateStr: string) => {
  if (attendanceRefetching[dateStr]) return
  attendanceRefetching[dateStr] = true
  try {
    await request.post(`/api/oa-sync/attendance/${dateStr}/refetch`, {}, { timeout: 120000 })
    window.dispatchEvent(new CustomEvent('app-toast', { detail: { text: '该日考勤已从 OA 重新抓取', type: 'success' } }))
    // refreshTrigger 只驱动 weeklyGroups 重算，不会重新拉数据；必须整月重拉才能拿到新考勤
    await fetchMonthlyReports(selectedMonth.value, true)
  } catch {
    // 错误提示已由 request 拦截器统一 toast（如 OA 无数据/浏览器被同步占用）
  } finally {
    attendanceRefetching[dateStr] = false
  }
}

const leaveModal = reactive({
  isOpen: false,
  dateStr: '',
  dayLabel: '',
  hasLeave: false,
  leaveType: null as number | null,
  period: 1,
  reason: ''
})

const openLeaveModal = (day: DayItem) => {
  leaveModal.dateStr = day.dateStr
  leaveModal.dayLabel = day.dayLabel
  const leave = leavesMap.value[day.dateStr]
  leaveModal.hasLeave = !!leave
  leaveModal.leaveType = leave ? leave.leaveType : null
  leaveModal.period = leave ? leave.period : 1
  leaveModal.reason = leave && leave.reason ? leave.reason : ''
  isLeaveTypeDropdownOpen.value = false
  isLeavePeriodDropdownOpen.value = false
  leaveModal.isOpen = true
}

const isLeaveTypeDropdownOpen = ref(false)
const isLeavePeriodDropdownOpen = ref(false)

const leaveTypeLabel = computed(() =>
  LEAVE_TYPE_OPTIONS.find(o => o.value === leaveModal.leaveType)?.label || '请选择请假类型'
)
const leavePeriodLabel = computed(() =>
  LEAVE_PERIOD_OPTIONS.find(o => o.value === leaveModal.period)?.label || '请选择请假时段'
)

const selectLeaveType = (value: number) => {
  leaveModal.leaveType = value
  isLeaveTypeDropdownOpen.value = false
}

const selectLeavePeriod = (value: number) => {
  leaveModal.period = value
  isLeavePeriodDropdownOpen.value = false
}

const saveLeave = async () => {
  if (!leaveModal.leaveType) {
    const event = new CustomEvent('app-toast', { detail: { text: '请选择请假类型。', type: 'error' } })
    window.dispatchEvent(event)
    return
  }
  try {
    const res = await request.put<any, ApiResult<any>>(`/api/daily-reports/${leaveModal.dateStr}/leave`, {
      leaveType: leaveModal.leaveType,
      period: leaveModal.period,
      reason: leaveModal.reason.trim() || null
    })
    if (res && res.code === 200 && res.data) {
      leavesMap.value[leaveModal.dateStr] = res.data
      refreshTrigger.value++
    }
    leaveModal.isOpen = false
    const event = new CustomEvent('app-toast', { detail: { text: `${leaveModal.dayLabel}请假记录已保存！` } })
    window.dispatchEvent(event)
    // 请假保存同样会触发后端自动同步（仅保存的那天），同步状态在周栏展示
    setTimeout(() => pollStatus(mondayOfDateStr(leaveModal.dateStr)), 3000)
  } catch (err) {
    console.error('Failed to save leave:', err)
    const event = new CustomEvent('app-toast', { detail: { text: '保存失败，请稍后重试。', type: 'error' } })
    window.dispatchEvent(event)
  }
}

const deleteLeave = async () => {
  try {
    await request.delete(`/api/daily-reports/${leaveModal.dateStr}/leave`)
    delete leavesMap.value[leaveModal.dateStr]
    refreshTrigger.value++
    leaveModal.isOpen = false
    const event = new CustomEvent('app-toast', { detail: { text: `${leaveModal.dayLabel}请假记录已取消！` } })
    window.dispatchEvent(event)
    // 取消请假也会触发后端自动同步，周栏跟着刷新同步状态
    setTimeout(() => pollStatus(mondayOfDateStr(leaveModal.dateStr)), 3000)
  } catch (err) {
    console.error('Failed to delete leave:', err)
    const event = new CustomEvent('app-toast', { detail: { text: '取消失败，请稍后重试。', type: 'error' } })
    window.dispatchEvent(event)
  }
}

const confirmModal = reactive({
  isOpen: false,
  dateStr: '',
  dayLabel: ''
})

const confirmClearDayReport = (day: DayItem) => {
  confirmModal.dateStr = day.dateStr
  confirmModal.dayLabel = day.dayLabel
  confirmModal.isOpen = true
}

const clearDailyReport = async () => {
  try {
    await request.delete(`/api/daily-reports/${confirmModal.dateStr}`)
    delete reportsMap.value[confirmModal.dateStr]
    confirmModal.isOpen = false
    refreshTrigger.value++
    
    const event = new CustomEvent('app-toast', { detail: { text: `${confirmModal.dayLabel}日报内容已清除！` } })
    window.dispatchEvent(event)
  } catch (err) {
    console.error('Failed to delete daily report:', err)
    const event = new CustomEvent('app-toast', { detail: { text: '清除失败，请稍后重试。', type: 'error' } })
    window.dispatchEvent(event)
  }
}

const fetchMonthlyReports = async (monthStr: string, keepScroll = false) => {
  isLoadingReports.value = true
  try {
    const res = await request.get<any, ApiResult<any>>(`/api/daily-reports?month=${monthStr}`)
    if (res && res.code === 200 && res.data && res.data.reports) {
      const map: Record<string, any> = {}
      res.data.reports.forEach((rep: any) => {
        map[rep.reportDate] = rep
      })
      reportsMap.value = map
      const leaveMap: Record<string, any> = {}
      ;(res.data.leaves || []).forEach((lv: any) => {
        leaveMap[lv.leaveDate] = lv
      })
      leavesMap.value = leaveMap
      monthSummary.value = res.data.attendanceSummary || null
      attendanceMap.value = res.data.attendances || {}
      if (!keepScroll) scrollToTodayWeek()
    } else {
      reportsMap.value = {}
      leavesMap.value = {}
      monthSummary.value = null
      attendanceMap.value = {}
    }
  } catch (err) {
    console.error('Failed to fetch monthly daily reports:', err)
    reportsMap.value = {}
    leavesMap.value = {}
    monthSummary.value = null
    attendanceMap.value = {}
  } finally {
    isLoadingReports.value = false
  }
}

watch(selectedMonth, (newMonth) => {
  if (newMonth) {
    fetchMonthlyReports(newMonth)
  }
}, { immediate: true })

const groupedAvailableTodos = computed(() => {
  const groupsMap = new Map<number | null, any[]>()
  
  editorModal.availableTodos.forEach(todo => {
    const catId = todo.categoryId
    if (!groupsMap.has(catId)) {
      groupsMap.set(catId, [])
    }
    groupsMap.get(catId)!.push(todo)
  })
  
  const list: { categoryId: number | null; categoryName: string; categoryColor: string; todos: any[] }[] = []
  
  groupsMap.forEach((todos, catId) => {
    let categoryName = '无分类'
    let categoryColor = '#94a3b8' // Slate gray
    
    if (catId !== null) {
      const cat = todoStore.categories.find(c => c.id === catId)
      if (cat) {
        categoryName = cat.name
        categoryColor = cat.color
      }
    }
    
    list.push({
      categoryId: catId,
      categoryName,
      categoryColor,
      todos
    })
  })
  
  // Sort groups so that '无分类' is at the end, other categories sorted by their index in todoStore.sortedCategories
  return list.sort((a, b) => {
    if (a.categoryId === null) return 1
    if (b.categoryId === null) return -1
    const idxA = todoStore.sortedCategories.findIndex(c => c.id === a.categoryId)
    const idxB = todoStore.sortedCategories.findIndex(c => c.id === b.categoryId)
    const orderA = idxA !== -1 ? idxA : 999
    const orderB = idxB !== -1 ? idxB : 999
    return orderA - orderB
  })
})

// Load todos and load local storage records
const weeklyGroups = computed(() => {
  // Reactivity trigger dependency
  refreshTrigger.value
  
  const [year, month] = selectedMonth.value.split('-').map(Number)
  const daysInMonth = new Date(year, month, 0).getDate()
  
  const allDays: DayItem[] = []
  
  for (let d = 1; d <= daysInMonth; d++) {
    const dStr = String(d).padStart(2, '0')
    const mStr = String(month).padStart(2, '0')
    const dateStr = `${year}-${mStr}-${dStr}`
    
    // Check holiday status
    const { type, label } = getDateType(dateStr)
    
    // Filter out weekends and holidays if hideOffDays is checked
    if (filterSettings.hideOffDays && (type === 'weekend' || type === 'holiday')) {
      continue
    }
    
    // Get todos of the day from todoStore
    const dayTodos = todoStore.todos.filter(t => t.status !== 'deleted' && t.planDate === dateStr)
    
    // Load report items from backend reportsMap
    const savedItems: DailyReportItem[] = []
    const reportData = reportsMap.value[dateStr]
    if (reportData && reportData.items) {
      reportData.items.forEach((item: any) => {
        const relatedTodo = item.todos && item.todos.length > 0 ? item.todos[0] : null
        let todoStatus: string | undefined = undefined
        if (relatedTodo) {
          todoStatus = (relatedTodo.status === '1' || relatedTodo.status === 'done') ? 'done' : 'pending'
        }
        const todoDateStr = relatedTodo && relatedTodo.createdAt ? relatedTodo.createdAt.split('T')[0] : undefined
        let associatedTodoDateLabel: string | undefined = undefined
        if (todoDateStr && todoDateStr !== dateStr) {
          const parts = todoDateStr.split('-')
          if (parts.length === 3) {
            associatedTodoDateLabel = `${parseInt(parts[1])}月${parseInt(parts[2])}日`
          } else {
            associatedTodoDateLabel = todoDateStr
          }
        }

        savedItems.push({
          id: item.id?.toString() || (Date.now() + Math.random()).toString(),
          content: item.content,
          progress: item.progress,
          associatedTodoId: relatedTodo ? relatedTodo.id : null,
          associatedTodoTitle: relatedTodo ? relatedTodo.title : undefined,
          associatedTodoStatus: todoStatus,
          associatedTodoDateLabel
        })
      })
    }
    
    // Format week day index
    const dateObj = new Date(dateStr)
    const weekDays = ['周日', '周防', '周二', '周三', '周四', '周五', '周六'] // Will correct to standard index
    const weekDayLabel = ['周日', '周一', '周二', '周三', '周四', '周五', '周六'][dateObj.getDay()]
    
    allDays.push({
      dateStr,
      dayLabel: `${parseInt(mStr)}月${d}日`,
      weekDayLabel,
      type,
      typeLabel: label,
      todos: dayTodos,
      savedItems,
      leave: leavesMap.value[dateStr] || null,
      attendance: reportData?.attendance || attendanceMap.value[dateStr] || null
    })
  }
  
  // Group into weeks
  const groups: WeekGroup[] = []
  let currentWeekNum = 1
  let currentWeekDays: DayItem[] = []
  
  allDays.forEach((day) => {
    const dateObj = new Date(day.dateStr)
    const dayOfWeek = dateObj.getDay() // 0 is Sunday, 1 is Monday, etc.
    
    // Grouping rule: Start a new week on Monday (dayOfWeek === 1) or when it is the first element
    if (currentWeekDays.length > 0 && dayOfWeek === 1) {
      // Push completed week
      const startLabel = formatRangeLabel(currentWeekDays[0].dateStr)
      const endLabel = formatRangeLabel(currentWeekDays[currentWeekDays.length - 1].dateStr)
      groups.push({
        weekNum: currentWeekNum++,
        weekRangeLabel: `${startLabel} ~ ${endLabel}`,
        days: currentWeekDays
      })
      currentWeekDays = []
    }
    currentWeekDays.push(day)
  })
  
  // Push the final week
  if (currentWeekDays.length > 0) {
    const startLabel = formatRangeLabel(currentWeekDays[0].dateStr)
    const endLabel = formatRangeLabel(currentWeekDays[currentWeekDays.length - 1].dateStr)
    groups.push({
      weekNum: currentWeekNum,
      weekRangeLabel: `${startLabel} ~ ${endLabel}`,
      days: currentWeekDays
    })
  }
  
  return groups
})

const formatRangeLabel = (dateStr: string) => {
  const [, m, d] = dateStr.split('-')
  return `${m}.${d}`
}

// ===================== OA 同步 =====================

type SyncState = {
  status: 'running' | 'success' | 'failed'
  step?: string
  errorMsg?: string
  /** OA 工时提交截止时间 */
  deadline?: string
  /** OA 端该周工时是否已填报（已提交） */
  oaSubmitted?: boolean
  /** 该周已结束（进入下一周，如周一）仍未提交 → 高亮提醒 */
  needSubmit?: boolean
  /** 已过 OA 截止时间仍未提交 */
  deadlineOverdue?: boolean
}
const syncStates = reactive<Record<string, SyncState>>({})
/** 周标题栏"同步动作状态"隐藏标记：完成（成功/失败）15 秒后隐藏，提交提醒不受影响 */
const weekActionHidden = reactive<Record<string, boolean>>({})
const weekActionHideTimers = new Map<string, ReturnType<typeof setTimeout>>()
const syncTimers = new Map<string, ReturnType<typeof setInterval>>()

/** 取某周组的周一日期（后端按平台周归一，需传周一） */
const weekKeyOf = (group: WeekGroup) => {
  const first = group.days[0].dateStr
  const [y, m, d] = first.split('-').map(Number)
  const dt = new Date(y, m - 1, d)
  const dow = dt.getDay() === 0 ? 7 : dt.getDay()
  dt.setDate(dt.getDate() - (dow - 1))
  const yy = dt.getFullYear()
  const mm = String(dt.getMonth() + 1).padStart(2, '0')
  const dd = String(dt.getDate()).padStart(2, '0')
  return `${yy}-${mm}-${dd}`
}

/** 仅本周与上周提供同步（OA 工时填报有时效，更早的周协同已关闭） */
const isSyncableWeek = (group: WeekGroup) => {
  const key = weekKeyOf(group)
  const now = new Date()
  const dow = now.getDay() === 0 ? 7 : now.getDay()
  const thisMonday = new Date(now.getFullYear(), now.getMonth(), now.getDate() - (dow - 1))
  const [y, m, d] = key.split('-').map(Number)
  const weekStart = new Date(y, m - 1, d)
  const lastMonday = new Date(thisMonday)
  lastMonday.setDate(lastMonday.getDate() - 7)
  return weekStart.getTime() === thisMonday.getTime() || weekStart.getTime() === lastMonday.getTime()
}

/** 截止时间短格式：MM-DD HH:mm */
const formatShortTime = (deadline?: string) => {
  if (!deadline) return ''
  const dt = new Date(deadline)
  const mm = String(dt.getMonth() + 1).padStart(2, '0')
  const dd = String(dt.getDate()).padStart(2, '0')
  const hh = String(dt.getHours()).padStart(2, '0')
  const mi = String(dt.getMinutes()).padStart(2, '0')
  return `${mm}-${dd} ${hh}:${mi}`
}

/** 按日期串算所在周的周一（保存日报后定位该周同步状态用） */
const mondayOfDateStr = (dateStr: string) => {
  const [y, m, d] = dateStr.split('-').map(Number)
  const dt = new Date(y, m - 1, d)
  const dow = dt.getDay() === 0 ? 7 : dt.getDay()
  dt.setDate(dt.getDate() - (dow - 1))
  const yy = dt.getFullYear()
  const mm = String(dt.getMonth() + 1).padStart(2, '0')
  const dd = String(dt.getDate()).padStart(2, '0')
  return `${yy}-${mm}-${dd}`
}

/** 同步动作完成后 15 秒隐藏周标题栏动作状态（提交提醒常驻） */
const scheduleWeekActionHide = (key: string) => {
  const old = weekActionHideTimers.get(key)
  if (old) clearTimeout(old)
  weekActionHideTimers.set(key, setTimeout(() => {
    weekActionHidden[key] = true
    weekActionHideTimers.delete(key)
  }, 15_000))
}

/** 由同步日志推出该周的提交提醒标识（截止时间 / 是否已在 OA 提交 / 待提交 / 已过截止） */
const remindFlagsOf = (key: string, log: OaSyncLog) => {
  const deadline = log.deadline || undefined
  const oaSubmitted = log.oaSubmitted === true
  const now = new Date()
  const [wy, wm, wd] = key.split('-').map(Number)
  // 该周的下周一 = weekStart + 7 天（进入下一周仍未提交 → 需要提交）
  const nextWeekStart = new Date(wy, wm - 1, wd + 7)
  const deadlineAt = deadline ? new Date(deadline) : null
  return {
    deadline,
    oaSubmitted,
    needSubmit: !oaSubmitted && now.getTime() >= nextWeekStart.getTime(),
    deadlineOverdue: !oaSubmitted && !!deadlineAt && now.getTime() > deadlineAt.getTime()
  }
}

const applyLog = (key: string, log: OaSyncLog | null) => {
  if (!log) return
  // 残留「运行中」日志兜底：开始超 10 分钟仍运行中视为进程中断，直接按失败展示（可重试）
  if (log.status === OA_SYNC_STATUS.RUNNING && log.startTime &&
      Date.now() - new Date(log.startTime).getTime() > 10 * 60 * 1000) {
    syncStates[key] = { status: 'failed', errorMsg: '同步中断（超时），请重试', ...remindFlagsOf(key, log) }
    return
  }
  if (log.status === OA_SYNC_STATUS.RUNNING) {
    syncStates[key] = { status: 'running', step: log.step || '同步中' }
    weekActionHidden[key] = false
    const old = weekActionHideTimers.get(key)
    if (old) { clearTimeout(old); weekActionHideTimers.delete(key) }
    return
  }
  if (log.status === OA_SYNC_STATUS.FAILED) {
    // 失败同样带出提醒标识：请假等 OA 审批期间每天自动重试，最新一条常是失败，提交提醒不能跟着消失
    syncStates[key] = { status: 'failed', errorMsg: log.errorMsg || '未知原因', ...remindFlagsOf(key, log) }
    scheduleWeekActionHide(key)
    return
  }
  // 成功
  syncStates[key] = { status: 'success', ...remindFlagsOf(key, log) }
  scheduleWeekActionHide(key)
}

/** 状态文案配色：待提交高亮为警告色 */
const syncStatusClass = (key: string) => {
  const st = syncStates[key]
  if (!st) return 'sync-success'
  if (st.status !== 'success') return 'sync-' + st.status
  if (st.oaSubmitted) return 'sync-success'
  if (st.deadlineOverdue) return 'sync-failed'
  return st.needSubmit ? 'sync-urgent' : 'sync-success'
}

/** 轮询同步状态（2s 一次，上限 5 分钟；自动同步日志为异步创建，前 20s 查不到时保持等待） */
const pollStatus = (key: string) => {
  if (syncTimers.has(key)) return
  const startedAt = Date.now()
  const timer = setInterval(async () => {
    try {
      const res = await getOaSyncStatus(key)
      if (!res.data) {
        // 宽限：保存触发的新日志可能还没落库
        if (Date.now() - startedAt > 20_000) {
          clearInterval(timer!)
          syncTimers.delete(key)
        }
        return
      }
      applyLog(key, res.data)
      const stillRunning = res.data?.status === OA_SYNC_STATUS.RUNNING
      const timeout = Date.now() - startedAt > 5 * 60 * 1000
      if (!stillRunning || timeout) {
        clearInterval(timer!)
        syncTimers.delete(key)
        if (stillRunning) {
          syncStates[key] = { status: 'failed', errorMsg: '同步超时，请稍后在 OA 确认' }
        }
      }
    } catch {
      clearInterval(timer!)
      syncTimers.delete(key)
    }
  }, 2000)
  syncTimers.set(key, timer)
}

const handleSyncOa = async (group: WeekGroup) => {
  const key = weekKeyOf(group)
  if (syncStates[key]?.status === 'running') return
  weekActionHidden[key] = false
  try {
    await triggerOaSync(key)
    syncStates[key] = { status: 'running', step: '准备同步' }
    window.dispatchEvent(new CustomEvent('app-toast', { detail: { text: '已开始同步到 OA，约需 1-3 分钟', type: 'success' } }))
    pollStatus(key)
  } catch (err: any) {
    // 错误 toast 已由 request 拦截器统一弹出，这里同步内联状态
    syncStates[key] = { status: 'failed', errorMsg: err.message || '触发失败' }
  }
}

// ===================== 手动标记已在 OA 提交 =====================
const markSubmittedModal = reactive({ isOpen: false, weekKey: '' })

const openMarkSubmitted = (group: WeekGroup) => {
  markSubmittedModal.weekKey = weekKeyOf(group)
  markSubmittedModal.isOpen = true
}

const confirmMarkSubmitted = async () => {
  const key = markSubmittedModal.weekKey
  try {
    const res = await request.post(`/api/oa-sync/weeks/${key}/mark-submitted`)
    if (res.data) applyLog(key, res.data)
    window.dispatchEvent(new CustomEvent('app-toast', { detail: { text: '已标记该周周报在 OA 提交', type: 'success' } }))
  } catch {
    // 错误提示已由 request 拦截器统一 toast
  } finally {
    markSubmittedModal.isOpen = false
  }
}

// 月度数据加载后，初始化各周已有的同步状态（页面刷新后恢复展示）
watch(weeklyGroups, (groups) => {
  groups.forEach(async (group) => {
    const key = weekKeyOf(group)
    if (syncStates[key]) return
    try {
      const res = await getOaSyncStatus(key)
      applyLog(key, res.data)
      if (res.data?.status === OA_SYNC_STATUS.RUNNING) pollStatus(key)
    } catch {
      // 忽略：视为未同步
    }
  })
}, { immediate: true })

const getTodoTitle = (todos: any[], todoId: number) => {
  const todo = todos.find(t => t.id === todoId)
  return todo ? todo.title : ''
}

const getTodoStatus = (todos: any[], todoId: number) => {
  const todo = todos.find(t => t.id === todoId)
  return todo ? todo.status : 'pending'
}

const getTodoStatusLabel = (todos: any[], todoId: number) => {
  const todo = todos.find(t => t.id === todoId)
  return todo ? (todo.status === 'done' ? '已完成' : '进行中') : ''
}

const openEditorModal = async (day: DayItem) => {
  editorModal.dateStr = day.dateStr
  editorModal.dayLabel = day.dayLabel
  editorModal.weekDayLabel = day.weekDayLabel
  editorModal.availableTodos = [] // Clear first to show fresh list
  editorModal.suggestions = []

  const hadSavedItems = day.savedItems.length > 0
  if (hadSavedItems) {
    editorModal.items = JSON.parse(JSON.stringify(day.savedItems))
  } else {
    editorModal.items = [{ id: Date.now().toString(), content: '', progress: 100, associatedTodoId: null }]
  }

  editorModal.isOpen = true

  // 同时拉当天待办与「已完成公司待办」建议
  const [freshTodos, suggRes] = await Promise.all([
    todoStore.fetchTodosByDate(day.dateStr),
    request.get(`/api/daily-reports/${day.dateStr}/suggestions`).catch(() => ({ data: [] as SuggestItem[] }))
  ])
  const suggestions = ((suggRes as any)?.data || []) as SuggestItem[]
  editorModal.suggestions = suggestions
  // 建议里的待办可能不在当天待办列表里，合并进去保证关联标题/状态能显示
  const merged = [...freshTodos]
  suggestions.forEach(s => {
    if (!merged.some(t => t.id === s.todoId)) {
      merged.push({ id: s.todoId, title: s.content, status: 'done' } as any)
    }
  })
  editorModal.availableTodos = merged

  // 还没写过日报：直接用建议填充，省掉手动逐条选择
  if (!hadSavedItems && suggestions.length > 0) {
    editorModal.items = suggestions.map(toSuggestionItem)
  }
}

const toSuggestionItem = (s: SuggestItem) => ({
  id: `sugg-${s.todoId}`,
  content: s.content,
  progress: s.progress ?? 100,
  associatedTodoId: s.todoId
})

/** 还没带入的建议（按关联待办去重，避免重复添加） */
const remainingSuggestions = computed(() => {
  const used = new Set(
    editorModal.items.map(i => i.associatedTodoId).filter((id): id is number => !!id)
  )
  return editorModal.suggestions.filter(s => !used.has(s.todoId))
})

/** 一键把剩余建议追加为日报项 */
const applySuggestions = () => {
  const remaining = remainingSuggestions.value
  if (remaining.length === 0) return
  if (editorModal.items.length === 1
      && !editorModal.items[0].content.trim()
      && !editorModal.items[0].associatedTodoId) {
    editorModal.items = []
  }
  editorModal.items.push(...remaining.map(toSuggestionItem))
}

const addEditorItem = () => {
  editorModal.items.push({
    id: (Date.now() + Math.random()).toString(),
    content: '',
    progress: 100,
    associatedTodoId: null
  })
}

const removeEditorItem = (idx: number) => {
  editorModal.items.splice(idx, 1)
}

const saveDailyReportItems = async () => {
  const dateStr = editorModal.dateStr

  // Filter out completely empty items
  const cleaned = editorModal.items.filter(item => item.content.trim() !== '')

  // 禁用词客户端拦截（后端保存另有兜底校验）
  const hitItems = cleaned
    .map((item, i) => ({ idx: i + 1, hits: forbiddenHits(item.content) }))
    .filter(x => x.hits.length > 0)
  if (hitItems.length > 0) {
    const words = [...new Set(hitItems.flatMap(h => h.hits))].join('、')
    const event = new CustomEvent('app-toast', {
      detail: { text: `第${hitItems.map(h => h.idx).join('、')}项包含禁用词：${words}，请修改或使用 AI 改写`, type: 'error' }
    })
    window.dispatchEvent(event)
    return
  }

  try {
    if (cleaned.length === 0) {
      // Call delete endpoint if report is cleared
      await request.delete(`/api/daily-reports/${dateStr}`)
      delete reportsMap.value[dateStr]
    } else {
      // Call save endpoint
      const payload = {
        items: cleaned.map(item => ({
          content: item.content,
          progress: item.progress || 100,
          todoIds: item.associatedTodoId ? [item.associatedTodoId] : []
        }))
      }
      const res = await request.put<any, ApiResult<any>>(`/api/daily-reports/${dateStr}`, payload)
      if (res && res.code === 200 && res.data) {
        reportsMap.value[dateStr] = res.data
      }
    }
    editorModal.isOpen = false
    refreshTrigger.value++
    // 自动同步由后端异步触发（仅保存的那天），同步状态在周栏展示
    const weekKey = mondayOfDateStr(dateStr)
    setTimeout(() => pollStatus(weekKey), 3000)
  } catch (err) {
    console.error('Failed to save daily report:', err)
    const event = new CustomEvent('app-toast', { detail: { text: '保存失败，请稍后重试。', type: 'error' } })
    window.dispatchEvent(event)
  }
}

// ===================== 禁用词合规 + AI 改写 =====================
const forbiddenWords = ref<string[]>([])

/** 文本命中的禁用词（忽略大小写，按清单顺序去重） */
const forbiddenHits = (content: string | null | undefined): string[] => {
  if (!content || !forbiddenWords.value.length) return []
  const lower = content.toLowerCase()
  return forbiddenWords.value.filter(w => lower.includes(w.toLowerCase()))
}

const rewriteState = reactive({ itemId: '', result: '', loading: false })
const rewriteStillForbidden = computed(() => !!rewriteState.result && forbiddenHits(rewriteState.result).length > 0)

const openRewrite = (item: { id: string; content: string; associatedTodoId: number | null }) => {
  rewriteState.itemId = item.id
  rewriteState.result = ''
  doRewrite(item)
}
const closeRewrite = () => {
  rewriteState.itemId = ''
}

const doRewrite = async (item: { id: string; content: string; associatedTodoId: number | null }) => {
  if (rewriteState.loading) return
  rewriteState.loading = true
  try {
    // 待办标题/描述作为改写辅助上下文（只换说法不换事实）
    const todo = item.associatedTodoId
      ? (editorModal.availableTodos as any[]).find(t => t.id === item.associatedTodoId)
      : null
    const res = await request.post('/api/daily-reports/rewrite', {
      content: item.content,
      todoTitle: todo?.title || '',
      todoNote: todo?.content || ''
    }, { timeout: 120000 })
    rewriteState.result = (res.data as string) || ''
  } catch {
    // 错误提示已由 request 拦截器统一 toast（如改写结果仍含禁用词 4902）
  } finally {
    rewriteState.loading = false
  }
}

const applyRewrite = (item: { content: string }) => {
  if (!rewriteState.result.trim()) return
  item.content = rewriteState.result.trim()
  closeRewrite()
}

onMounted(async () => {
  try {
    const res = await request.get('/api/daily-reports/forbidden-words')
    forbiddenWords.value = (res.data as string[]) || []
  } catch {
    // 拉取失败仅无实时提示，保存仍有后端兜底校验
  }
})

const copyStructuredDayReport = async (day: DayItem) => {
  let content = ''
  day.savedItems.forEach((item, idx) => {
    content += `${idx + 1}、${item.content}，进度${item.progress}%\n`
  })
  
  try {
    await navigator.clipboard.writeText(content.trim())
    const event = new CustomEvent('app-toast', { detail: { text: `${day.dayLabel}日报内容已复制！` } })
    window.dispatchEvent(event)
  } catch (err) {
    const event = new CustomEvent('app-toast', { detail: { text: '复制失败，请手动选择复制。', type: 'error' } })
    window.dispatchEvent(event)
  }
}

onMounted(async () => {
  document.addEventListener('click', closeAllDropdowns)
  if (authStore.currentUser) {
    todoStore.refreshTodayTodos(authStore.currentUser.userId)
    await todoStore.refreshCategories(authStore.currentUser.userId)
  }
  scrollToTodayWeek()
})

onBeforeUnmount(() => {
  document.removeEventListener('click', closeAllDropdowns)
})
</script>

<style scoped>
.daily-report-view {
  max-width: 1100px;
  margin: 0 auto;
  padding-bottom: 50px;
}

/* Header Styles */
.view-header {
  background-color: var(--bg-card);
  border-radius: var(--radius-lg);
  padding: 24px 32px;
  margin-bottom: 24px;
  box-shadow: var(--shadow-sm);
  border: 1px solid var(--border-light);
}

.title-row h2 {
  font-size: 22px;
  font-weight: 800;
  color: var(--text-main);
  margin: 0 0 4px 0;
}

.subtitle-lbl {
  font-size: 13.5px;
  color: var(--text-muted);
  margin: 0;
}

/* 标题框中间的考勤统计表格（样式对齐 TodayView 标题统计栏） */
.stats-bar {
  flex: 1;
  max-width: 460px;
  padding: 10px 20px;
}
.stats-info {
  display: flex;
  justify-content: space-around;
  align-items: center;
}
.stat-item {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 2px;
}
.stat-val {
  font-size: 20px;
  font-weight: 700;
  color: var(--text-main);
}
.stat-lbl {
  font-size: 11px;
  color: var(--text-muted);
  font-weight: 600;
}
.stat-divider {
  width: 1px;
  height: 28px;
  background-color: var(--border-medium);
}

/* 标题框中间的考勤统计表格（样式对齐今日待办标题统计栏） */
.stats-bar {
  flex: 1;
  max-width: 460px;
  padding: 10px 20px;
}
.stats-info {
  display: flex;
  justify-content: space-around;
  align-items: center;
}
.stat-item {
  display: flex;
  flex-direction: column;
  align-items: center;
}
.stat-val {
  font-size: 20px;
  font-weight: 700;
  color: var(--text-main);
}
.stat-lbl {
  font-size: 11px;
  color: var(--text-muted);
  font-weight: 600;
  margin-bottom: 2px;
}
.stat-divider {
  width: 1px;
  height: 28px;
  background-color: var(--border-medium);
}

.nav-arrow-btn:hover:not(:disabled) {
  background-color: #f1f5f9 !important;
  color: var(--primary) !important;
}

/* Empty State */
.empty-report-state {
  background-color: var(--bg-card);
  border: 1.5px dashed var(--border-medium);
  border-radius: var(--radius-lg);
  padding: 60px 24px;
  text-align: center;
  margin-top: 20px;
}

.empty-icon {
  font-size: 48px;
  margin-bottom: 16px;
}

.empty-report-state h3 {
  font-size: 18px;
  color: var(--text-main);
  margin-bottom: 8px;
  font-weight: 700;
}

.empty-report-state p {
  font-size: 13.5px;
  color: var(--text-muted);
}

/* Weekly Groups container */
.weekly-groups-container {
  display: flex;
  flex-direction: column;
  gap: 32px;
}

.week-card-box {
  background-color: var(--bg-card);
  border: 1px solid var(--border-light);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow-md);
  overflow: hidden;
  transition: transform var(--transition-normal), box-shadow var(--transition-normal);
}

.week-card-box:hover {
  transform: translateY(-2px);
  box-shadow: var(--shadow-lg);
}

.week-header-row {
  background-color: var(--bg-body);
  padding: 12px 20px;
  border-bottom: 1.5px solid var(--border-medium);
  display: flex;
  align-items: center;
  gap: 12px;
}

.week-num-badge {
  background-color: var(--primary-light);
  color: var(--primary);
  font-size: 12px;
  font-weight: 800;
  padding: 4px 10px;
  border-radius: 4px;
  border: 1px solid rgba(37, 99, 235, 0.1);
}

.week-range-label {
  font-size: 13.5px;
  font-weight: 600;
  color: var(--text-muted);
}

.week-sync-area {
  margin-left: auto;
  display: flex;
  align-items: center;
  gap: 10px;
}

.week-sync-status {
  font-size: 12px;
  font-weight: 600;
}
.week-sync-status.sync-running {
  color: var(--primary);
}
.week-sync-status.sync-success {
  color: var(--success, #16a34a);
}
.week-sync-status.sync-failed {
  color: var(--danger, #dc2626);
}
.week-sync-status.sync-urgent {
  color: #d97706;
  background: #fef3c7;
  padding: 2px 8px;
  border-radius: 6px;
  font-weight: 800;
}
.week-sync-error {
  cursor: pointer;
  text-decoration: underline dotted;
}

.week-sync-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 26px;
  padding: 0 10px;
  font-size: 12px;
  font-weight: 700;
  color: var(--primary);
  background: var(--primary-light);
  border: 1px solid rgba(37, 99, 235, 0.2);
  border-radius: 6px;
  cursor: pointer;
  transition: all var(--transition-fast);
}
.week-sync-btn:hover:not(:disabled) {
  background: var(--primary);
  color: #fff;
}
.week-sync-btn:disabled {
  opacity: 0.7;
  cursor: not-allowed;
}

/* 手动标记已在 OA 提交（次要文字操作） */
.week-mark-btn {
  display: inline-flex;
  align-items: center;
  font-size: 11px;
  color: var(--text-muted);
  background: none;
  border: none;
  padding: 2px 4px;
  cursor: pointer;
  text-decoration: underline dotted;
  white-space: nowrap;
  flex-shrink: 0;
}
.week-mark-btn:hover:not(:disabled) {
  color: var(--primary);
}
.week-mark-btn:disabled {
  opacity: 0.6;
  cursor: not-allowed;
  text-decoration: none;
}

.week-sync-spinner {
  width: 12px;
  height: 12px;
  border: 2px solid rgba(37, 99, 235, 0.25);
  border-top-color: var(--primary);
  border-radius: 50%;
  animation: week-sync-spin 0.8s linear infinite;
}
@keyframes week-sync-spin {
  to { transform: rotate(360deg); }
}

.week-days-list {
  display: flex;
  flex-direction: column;
}

.day-report-item {
  display: grid;
  grid-template-columns: 160px 1fr auto;
  border-bottom: 1px solid var(--border-light);
  padding: 18px 20px;
  gap: 24px;
  align-items: center;
}

.day-report-item.is-today {
  border-left: 4px solid #ef4444;
  background-color: #fef2f2;
  padding-left: 16px;
}

.day-report-item:last-child {
  border-bottom: none;
}

/* Day meta styling */
.day-meta-info {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.day-date-label {
  display: flex;
  align-items: baseline;
  gap: 6px;
}

.day-number {
  font-size: 17px;
  font-weight: 800;
  color: var(--text-main);
}

.day-weekday {
  font-size: 13px;
  font-weight: 700;
  color: var(--text-muted);
}

.status-badge {
  display: inline-block;
  padding: 2.5px 8px;
  font-size: 11px;
  font-weight: 700;
  border-radius: 4px;
  width: fit-content;
}

.status-badge.workday {
  background-color: #f1f5f9;
  color: #475569;
  border: 1px solid #cbd5e1;
}

.status-badge.makeup {
  background-color: #fef3c7;
  color: #d97706;
  border: 1px solid #fcd34d;
}

.status-badge.weekend {
  background-color: #f1f5f9;
  color: #94a3b8;
}

.status-badge.holiday {
  background-color: #fee2e2;
  color: #dc2626;
  border: 1px solid #fca5a5;
}

/* Middle Day Tasks */
.day-tasks-section {
  display: flex;
  flex-direction: column;
  gap: 8px;
  background-color: rgba(248, 250, 252, 0.5);
  border: 1px dashed var(--border-medium);
  border-radius: 8px;
  padding: 12px;
  max-height: 180px;
  overflow-y: auto;
}

.section-title-wrap {
  display: flex;
  justify-content: space-between;
  align-items: center;
}

.section-title-wrap h5 {
  margin: 0;
  font-size: 13px;
  font-weight: 700;
  color: var(--text-main);
}

.todo-count-lbl {
  font-size: 11px;
  color: var(--text-muted);
  font-weight: 600;
}

.no-todos-tip {
  font-size: 12px;
  color: var(--text-muted);
  margin-top: 4px;
}

.day-todos-ul {
  list-style: none;
  padding: 0;
  margin: 0;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.day-todos-ul li {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12.5px;
  color: var(--text-main);
  line-height: 1.4;
}

.day-todos-ul li.done .todo-title-txt {
  text-decoration: line-through;
  color: var(--text-muted);
}

.todo-status-tag {
  font-size: 9.5px;
  font-weight: 800;
  padding: 1px 4px;
  border-radius: 3px;
}

.todo-status-tag.done {
  background-color: #dcfce7;
  color: #15803d;
}

.todo-status-tag.pending {
  background-color: #dbeafe;
  color: #1d4ed8;
}

.todo-title-txt {
  flex: 1;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.todo-prio-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  flex-shrink: 0;
}

.todo-prio-dot.high { background-color: #ef4444; }
.todo-prio-dot.medium { background-color: #eab308; }
.todo-prio-dot.low { background-color: #22c55e; }

/* Right Editor styling */
.day-editor-section {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.editor-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
}

.editor-header h5 {
  margin: 0;
  font-size: 13px;
  font-weight: 700;
  color: var(--text-main);
}

.editor-actions {
  display: flex;
  gap: 12px;
}

.btn-text-action {
  background: none;
  border: none;
  cursor: pointer;
  color: var(--primary);
  font-size: 12px;
  font-weight: 700;
  padding: 2px 4px;
  border-radius: 4px;
  transition: all var(--transition-fast);
}

.btn-text-action:hover {
  background-color: var(--primary-light);
}

.btn-text-action.copy-btn {
  color: #16a34a;
}

.btn-text-action.copy-btn:hover {
  background-color: rgba(22, 163, 74, 0.08);
}

.textarea-wrapper {
  position: relative;
  display: flex;
  flex-direction: column;
}

.report-textarea {
  width: 100%;
  border: 1.5px solid var(--border-medium);
  border-radius: 8px;
  padding: 10px 12px;
  font-size: 12.5px;
  line-height: 1.5;
  resize: vertical;
  color: var(--text-main);
  background-color: var(--bg-card);
  transition: all var(--transition-fast);
}

.report-textarea:focus {
  outline: none;
  border-color: var(--primary);
  box-shadow: 0 0 0 3px rgba(37, 99, 235, 0.15);
}

.autosave-indicator {
  position: absolute;
  bottom: 8px;
  right: 12px;
  font-size: 11px;
  font-weight: 700;
  color: #16a34a;
  opacity: 0;
  pointer-events: none;
  transition: opacity 0.3s ease;
}

.autosave-indicator.visible {
  opacity: 1;
}

/* Responsiveness */
@media (max-width: 950px) {
  .day-report-item {
    grid-template-columns: 140px 1fr;
    gap: 16px;
  }
  .day-editor-section {
    grid-column: span 2;
  }
}

@media (max-width: 650px) {
  .day-report-item {
    grid-template-columns: 1fr;
    gap: 12px;
  }
  .day-editor-section, .day-tasks-section {
    grid-column: span 1;
  }
}
/* Modal overlay styling */
.modal-overlay {
  position: fixed;
  top: 0;
  left: 0;
  right: 0;
  bottom: 0;
  background-color: rgba(15, 23, 42, 0.4);
  backdrop-filter: blur(4px);
  z-index: 2500;
  display: flex;
  align-items: center;
  justify-content: center;
}

.modal-content {
  background-color: var(--bg-card);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow-lg);
  border: 1px solid var(--border-light);
  width: 100%;
}

/* Action button styles matching TodayView */
.action-btn {
  background: none;
  border: none;
  cursor: pointer;
  color: var(--text-muted);
  padding: 6px;
  border-radius: var(--radius-sm);
  display: flex;
  align-items: center;
  justify-content: center;
  transition: all var(--transition-fast);
}

.action-btn svg {
  width: 16px;
  height: 16px;
}

.action-btn:hover {
  background-color: var(--border-light);
  color: var(--text-main);
}

.edit-action-btn:hover {
  background-color: var(--primary-light);
  color: var(--primary) !important;
}

.copy-action-btn:hover {
  background-color: rgba(22, 163, 74, 0.08);
  color: #16a34a !important;
}

.delete-action-btn:hover {
  background-color: rgba(239, 68, 68, 0.08);
  color: #ef4444 !important;
}

.leave-action-btn:hover {
  background-color: rgba(245, 158, 11, 0.1);
  color: #b45309 !important;
}

/* 请假徽章：悬停显示事由的自定义气泡（替代原生 title 提示） */
.leave-badge {
  position: relative;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-weight: 700;
  font-size: 11px;
  padding: 2px 8px;
  border-radius: 4px;
  background-color: #fef3c7;
  color: #b45309;
  width: fit-content;
  cursor: default;
}
/* 考勤打卡徽标（时间一行，迟到等说明另起一行） */
.attendance-badge {
  display: inline-flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 1px;
  font-size: 11.5px;
  font-weight: 700;
  padding: 2px 8px;
  border-radius: 10px;
  flex-shrink: 0;
}
.attendance-time-line {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  white-space: nowrap;
}
.attendance-status-line {
  font-size: 10.5px;
  font-weight: 600;
  white-space: nowrap;
  opacity: 0.9;
}
.attendance-badge.normal {
  background-color: #f0fdf4;
  border: 1px solid #bbf7d0;
  color: #16a34a;
}
.attendance-badge.abnormal {
  background-color: #fef2f2;
  border: 1px solid #fecaca;
  color: #dc2626;
}

/* 异常考勤的重新获取按钮 */
.attendance-refetch-btn {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  font-size: 11px;
  font-weight: 600;
  color: #dc2626;
  background: none;
  border: 1px dashed #fca5a5;
  border-radius: 8px;
  padding: 2px 7px;
  cursor: pointer;
  flex-shrink: 0;
  white-space: nowrap;
}
.attendance-refetch-btn:hover:not(:disabled) {
  background-color: #fef2f2;
  border-color: #dc2626;
}
.attendance-refetch-btn:disabled {
  opacity: 0.65;
  cursor: default;
}

.leave-badge[data-tooltip]::before {
  content: '';
  position: absolute;
  left: calc(100% + 3px);
  top: 50%;
  transform: translateY(-50%);
  border: 6px solid transparent;
  border-left-color: rgba(15, 23, 42, 0.92);
  border-right: none;
  z-index: 1200;
  opacity: 0;
  visibility: hidden;
  transition: opacity 0.15s ease;
  pointer-events: none;
}
.leave-badge[data-tooltip]::after {
  content: attr(data-tooltip);
  position: absolute;
  left: calc(100% + 10px);
  top: 50%;
  transform: translateY(-50%);
  background: rgba(15, 23, 42, 0.92);
  color: #fff;
  font-size: 12px;
  font-weight: 400;
  line-height: 1.5;
  padding: 6px 10px;
  border-radius: 6px;
  width: max-content;
  max-width: 240px;
  z-index: 1200;
  opacity: 0;
  visibility: hidden;
  transition: opacity 0.15s ease;
  pointer-events: none;
  box-shadow: 0 4px 12px rgba(0, 0, 0, 0.15);
}
.leave-badge[data-tooltip]:hover::before,
.leave-badge[data-tooltip]:hover::after {
  opacity: 1;
  visibility: visible;
}

/* 自定义下拉框交互样式（与其他页面保持一致） */
.beautiful-select-trigger:hover {
  border-color: #2563eb !important;
  box-shadow: 0 2px 8px rgba(37, 99, 235, 0.05);
}
.beautiful-select-trigger.is-active {
  border-color: #2563eb !important;
  box-shadow: 0 0 0 3px rgba(37, 99, 235, 0.12) !important;
}
.custom-dropdown-item:hover {
  background-color: #f1f5f9 !important;
}
.custom-dropdown-item.is-selected {
  background-color: #eff6ff !important;
}
.custom-dropdown-item.is-selected span {
  color: #2563eb !important;
}

/* Styled Buttons */
.btn {
  padding: 10px 20px;
  border-radius: var(--radius-md);
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
  transition: all var(--transition-fast);
  border: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
}

.btn-secondary {
  background-color: var(--border-medium);
  color: var(--text-muted);
}

.btn-secondary:hover {
  background-color: #cbd5e1;
  color: var(--text-main);
}

.btn-primary {
  background-color: var(--primary);
  color: #fff;
}

.btn-primary:hover {
  background-color: #1d4ed8;
}

.btn-primary:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}

/* 日报自动带入建议条 */
.suggest-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 8px 12px;
  background: #f0fdf4;
  border: 1px solid #bbf7d0;
  border-radius: 8px;
}
.suggest-text {
  font-size: 12.5px;
  color: #15803d;
  font-weight: 600;
}
</style>
