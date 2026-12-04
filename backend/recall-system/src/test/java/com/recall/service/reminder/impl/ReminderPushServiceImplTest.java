package com.recall.service.reminder.impl;

import com.recall.BaseTest;
import com.recall.service.reminder.DailyBriefingService;
import com.recall.service.reminder.ReminderPushService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;

/**
 * 今日简报推送测试：今天没有内容时不推送、不发请求。
 *
 * @author recall
 */
class ReminderPushServiceImplTest extends BaseTest {

    @Autowired
    private ReminderPushService reminderPushService;

    @MockBean
    private DailyBriefingService dailyBriefingService;

    @Test
    void pushToday_noBriefingContent_shouldSkipWithoutError() {
        when(dailyBriefingService.buildMarkdown(anyLong())).thenReturn(null);

        assertFalse(reminderPushService.pushToday(loginAsNewUser()));
    }

    @Test
    void pushEvening_noReviewContent_shouldSkipWithoutError() {
        when(dailyBriefingService.buildEveningMarkdown(anyLong())).thenReturn(null);

        assertFalse(reminderPushService.pushEvening(loginAsNewUser()));
    }
}
