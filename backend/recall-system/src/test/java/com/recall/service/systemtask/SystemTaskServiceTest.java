package com.recall.service.systemtask;

import com.recall.BaseTest;
import com.recall.common.api.ResultCode;
import com.recall.common.exception.BusinessException;
import com.recall.vo.systemtask.SystemTaskVO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 系统任务测试。
 * <p>
 * 重点：默认全部启用、开关可关闭、手动执行写执行记录、非法任务报错。
 *
 * @author recall
 */
@Transactional
class SystemTaskServiceTest extends BaseTest {

    @Autowired
    private SystemTaskService systemTaskService;

    @Test
    void list_shouldReturnAllTasksEnabledByDefault() {
        loginAsNewUser();

        List<SystemTaskVO> tasks = systemTaskService.list();

        assertEquals(7, tasks.size());
        assertTrue(tasks.stream().allMatch(SystemTaskVO::getEnabled), "无记录默认启用");
        assertTrue(tasks.stream().anyMatch(t -> "TODO_TEMPLATE".equals(t.getKey())));
        assertEquals(java.util.Set.of("OA", "企微", "系统"),
                tasks.stream().map(SystemTaskVO::getCategoryTitle).collect(java.util.stream.Collectors.toSet()));
    }

    @Test
    void setEnabled_shouldPersist() {
        loginAsNewUser();
        systemTaskService.setEnabled("DAILY_AUTOFILL", false);

        SystemTaskVO task = systemTaskService.list().stream()
                .filter(t -> "DAILY_AUTOFILL".equals(t.getKey())).findFirst().orElseThrow();

        assertFalse(task.getEnabled());
    }

    @Test
    void run_todoTemplate_shouldRecordResult() {
        loginAsNewUser();

        SystemTaskVO task = systemTaskService.run("TODO_TEMPLATE");

        assertNotNull(task.getLastRunAt());
        assertEquals(2, task.getLastStatus());
        assertTrue(task.getLastMessage().contains("生成待办"));
    }

    @Test
    void run_unknownKey_shouldReject() {
        loginAsNewUser();

        BusinessException ex = assertThrows(BusinessException.class,
                () -> systemTaskService.run("NOT_EXIST"));
        assertEquals(ResultCode.PARAM_VALIDATE_FAILED.getCode(), ex.getCode());
    }
}
