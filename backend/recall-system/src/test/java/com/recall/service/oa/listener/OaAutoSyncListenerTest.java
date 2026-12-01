package com.recall.service.oa.listener;

import com.recall.BaseTest;
import com.recall.entity.oa.OaUserConfig;
import com.recall.enums.OaSyncTriggerType;
import com.recall.service.oa.OaConfigService;
import com.recall.service.oa.OaSyncService;
import com.recall.service.oa.event.DailyChangedEvent;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.ApplicationEventPublisher;

import java.time.LocalDate;
import java.util.List;

import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * OA 自动同步监听器测试。
 * <p>
 * 验证「无事务时发布的变更事件也会被消费」：请假保存是单条写不开事务，
 * 监听器未开 fallbackExecution 时这类事件会被静默丢弃，请假保存后永不触发同步。
 * <p>
 * 本类不加 {@code @Transactional}——加了事务就验证不到无事务分支；
 * 配置与同步入口均 Mock，全程不写库（事件里的用户只是载体，无需真实存在）。
 *
 * @author recall
 */
class OaAutoSyncListenerTest extends BaseTest {

    private static final long USER_ID = 9527001L;
    private static final LocalDate DATE = LocalDate.of(2026, 11, 26);

    @MockBean
    private OaSyncService oaSyncService;
    @MockBean
    private OaConfigService oaConfigService;
    @Autowired
    private ApplicationEventPublisher eventPublisher;

    @Test
    void onDailyChanged_publishedWithoutTransaction_shouldStartSyncForThatDate() {
        stubAutoSync(true);

        // 等价于用户在请假弹窗点保存（无事务）后发布的事件
        eventPublisher.publishEvent(new DailyChangedEvent(USER_ID, DATE));

        verify(oaSyncService, timeout(5000)).startSync(USER_ID, DATE, OaSyncTriggerType.AUTO, List.of(DATE), null);
    }

    @Test
    void onDailyChanged_autoSyncOff_shouldNotSync() {
        stubAutoSync(false);

        eventPublisher.publishEvent(new DailyChangedEvent(USER_ID, DATE));

        // 监听器异步执行：等它确实读到配置，再断言没有触发同步
        verify(oaConfigService, timeout(5000)).loadByUserId(USER_ID);
        verifyNoInteractions(oaSyncService);
    }

    @Test
    void onDailyChanged_oaNotConfigured_shouldNotSync() {
        when(oaConfigService.loadByUserId(USER_ID)).thenReturn(null);

        eventPublisher.publishEvent(new DailyChangedEvent(USER_ID, DATE));

        verify(oaConfigService, timeout(5000)).loadByUserId(USER_ID);
        verifyNoInteractions(oaSyncService);
    }

    private void stubAutoSync(boolean autoSync) {
        OaUserConfig config = new OaUserConfig();
        config.setUserId(USER_ID);
        config.setAutoSync(autoSync);
        when(oaConfigService.loadByUserId(USER_ID)).thenReturn(config);
    }
}
