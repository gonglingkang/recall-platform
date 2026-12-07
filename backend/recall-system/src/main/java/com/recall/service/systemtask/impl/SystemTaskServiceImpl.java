package com.recall.service.systemtask.impl;

import com.recall.common.api.ResultCode;
import com.recall.common.context.UserContextHolder;
import com.recall.common.exception.BusinessException;
import com.recall.entity.oa.OaUserConfig;
import com.recall.entity.systemtask.TaskRunLog;
import com.recall.enums.SystemTaskKey;
import com.recall.service.daily.DailyReportAutoFillService;
import com.recall.service.oa.OaAttendanceSyncService;
import com.recall.service.oa.OaConfigService;
import com.recall.service.oa.OaMeetingSyncService;
import com.recall.service.oa.OaPerformanceInterviewService;
import com.recall.service.reminder.ReminderPushService;
import com.recall.service.systemtask.SystemTaskLogSupport;
import com.recall.service.systemtask.SystemTaskService;
import com.recall.service.systemtask.SystemTaskStateService;
import com.recall.service.systemtask.TaskRunLogService;
import com.recall.service.todo.TodoTemplateService;
import com.recall.vo.systemtask.SystemTaskVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 系统任务 Service 实现。
 * <p>
 * 手动执行按任务类型调用对应业务 Service；自动执行由各 Job 通过
 * {@link SystemTaskLogSupport#runAuto} 包装，两边共用同一份执行记录。
 *
 * @author recall
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SystemTaskServiceImpl implements SystemTaskService {

    private final SystemTaskStateService stateService;
    private final TaskRunLogService runLogService;
    private final SystemTaskLogSupport logSupport;
    private final OaAttendanceSyncService attendanceSyncService;
    private final OaMeetingSyncService meetingSyncService;
    private final OaConfigService oaConfigService;
    private final OaPerformanceInterviewService performanceInterviewService;
    private final ReminderPushService reminderPushService;
    private final DailyReportAutoFillService dailyReportAutoFillService;
    private final TodoTemplateService todoTemplateService;

    @Override
    public List<SystemTaskVO> list() {
        Long userId = UserContextHolder.requireUserId();
        return java.util.Arrays.stream(SystemTaskKey.values())
                .map(key -> toVO(key, userId))
                .toList();
    }

    @Override
    public void setEnabled(String key, boolean enabled) {
        SystemTaskKey task = requireTask(key);
        stateService.setEnabled(UserContextHolder.requireUserId(), task, enabled);
    }

    @Override
    public SystemTaskVO run(String key) {
        return run(key, null);
    }

    @Override
    public SystemTaskVO run(String key, java.time.LocalDate date) {
        SystemTaskKey task = requireTask(key);
        Long userId = UserContextHolder.requireUserId();
        logSupport.runManual(task, userId, () -> execute(task, userId, date));
        return toVO(task, userId);
    }

    @Override
    public String formatExample(String key) {
        SystemTaskKey task = requireTask(key);
        return switch (task) {
            case REMINDER_MORNING -> """
                    ## 今天（MM-dd 周X）

                    ### 📄 今天收集到的文档（N）
                    - [文档标题](文档链接)

                    ### 📅 今天的会议（N）
                    - **09:00-10:00** 会议主题 · 会议地点

                    ### ✅ 今天优先做（N）
                    - 【高】待办标题（逾期 N 天）

                    ### ⏰ 别忘了
                    - OA 工时截止 MM-dd HH:mm，记得提交
                    """;
            case REMINDER_EVENING -> """
                    ## 今天回顾（MM-dd 周X）

                    ### ✅ 已参加的会议（N）
                    - **09:00-10:00** 会议主题

                    ### ❌ 已取消的会议（N）
                    - 会议主题

                    ### ✅ 已完成的待办（N）
                    - 【中】待办标题
                    """;
            default -> null;
        };
    }

    /** 手动执行的具体动作；返回结果摘要 */
    private String execute(SystemTaskKey task, Long userId, java.time.LocalDate date) {
        switch (task) {
            case OA_ATTENDANCE -> {
                int handled = attendanceSyncService.syncAll();
                return "处理用户数 " + handled;
            }
            case OA_MEETINGS -> {
                int ok = 0;
                int fail = 0;
                for (OaUserConfig config : oaConfigService.listAll()) {
                    try {
                        meetingSyncService.syncUser(config);
                        ok++;
                    } catch (Exception e) {
                        fail++;
                    }
                }
                return "成功 " + ok + " 个用户，失败 " + fail + " 个";
            }
            case REMINDER_MORNING -> {
                boolean pushed = reminderPushService.pushToday(userId);
                return pushed ? "已推送早间简报" : "无内容或推送通道未配置";
            }
            case REMINDER_EVENING -> {
                boolean pushed = reminderPushService.pushEvening(userId);
                return pushed ? "已推送晚间回顾" : "无内容或推送通道未配置";
            }
            case PERFORMANCE_INTERVIEW -> {
                int found = 0;
                int filled = 0;
                for (OaUserConfig config : oaConfigService.listAll()) {
                    try {
                        var result = performanceInterviewService.scanAndFill(config);
                        if (result.found()) {
                            found++;
                        }
                        if (result.filled()) {
                            filled++;
                        }
                    } catch (Exception e) {
                        log.warn("手动执行绩效面谈失败: userId={}, err={}", config.getUserId(), e.getMessage());
                    }
                }
                return "发现 " + found + " 个，填写 " + filled + " 个";
            }
            case DAILY_AUTOFILL -> {
                boolean filled = date != null
                        ? dailyReportAutoFillService.autoFillDate(userId, date)
                        : dailyReportAutoFillService.autoFillToday(userId);
                return filled ? "已补充并保存日报" : "没有可补的内容";
            }
            case TODO_TEMPLATE -> {
                int generated = todoTemplateService.generateDueTodos();
                return "生成待办 " + generated + " 条";
            }
            default -> throw new BusinessException(ResultCode.PARAM_VALIDATE_FAILED, "未知任务: " + task);
        }
    }

    private SystemTaskVO toVO(SystemTaskKey key, Long userId) {
        SystemTaskVO vo = new SystemTaskVO();
        vo.setKey(key.name());
        vo.setCategory(key.getCategory().name());
        vo.setCategoryTitle(key.getCategory().getTitle());
        vo.setTitle(key.getTitle());
        vo.setDescription(key.getDescription());
        vo.setSchedule(key.getSchedule());
        vo.setEnabled(stateService.isEnabled(userId, key));
        TaskRunLog latest = runLogService.latest(userId, key);
        if (latest != null) {
            vo.setLastRunAt(latest.getStartedAt());
            vo.setLastStatus(latest.getStatus());
            vo.setLastMessage(latest.getMessage());
        }
        return vo;
    }

    private static SystemTaskKey requireTask(String key) {
        SystemTaskKey task = SystemTaskKey.of(key);
        if (task == null) {
            throw new BusinessException(ResultCode.PARAM_VALIDATE_FAILED, "未知任务: " + key);
        }
        return task;
    }
}
