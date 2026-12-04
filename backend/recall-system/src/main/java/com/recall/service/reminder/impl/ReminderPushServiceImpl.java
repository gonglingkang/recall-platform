package com.recall.service.reminder.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.recall.service.reminder.DailyBriefingService;
import com.recall.service.reminder.ReminderPushService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.Map;

/**
 * 今日简报推送实现：优先走本地企微智能机器人长连接服务，其次走群机器人 webhook。
 * <p>
 * 推送内容是「今天收集到的文档 + 今天的会议 + 今天优先做的事」；今天没有内容时不推送。
 *
 * @author recall
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReminderPushServiceImpl implements ReminderPushService {

    private final DailyBriefingService dailyBriefingService;

    @Value("${recall.reminder.wecom-webhook:}")
    private String webhook;

    /** 本地企微智能机器人长连接服务的推送地址（Node sidecar，为空则不用） */
    @Value("${recall.reminder.bot-endpoint:}")
    private String botEndpoint;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private RestClient restClient;

    @Override
    public boolean pushToday(Long userId) {
        String content = dailyBriefingService.buildMarkdown(userId);
        return pushContent(userId, content, "今日简报");
    }

    @Override
    public boolean pushEvening(Long userId) {
        String content = dailyBriefingService.buildEveningMarkdown(userId);
        return pushContent(userId, content, "晚间回顾");
    }

    @Override
    public boolean pushMessage(Long userId, String content) {
        return pushContent(userId, content, "业务通知");
    }

    /** 统一推送入口：未配置通道或内容为空时跳过 */
    private boolean pushContent(Long userId, String content, String label) {
        boolean hasBot = botEndpoint != null && !botEndpoint.isBlank();
        boolean hasWebhook = webhook != null && !webhook.isBlank();
        if (!hasBot && !hasWebhook) {
            log.info("未配置企微推送通道，跳过{}: userId={}", label, userId);
            return false;
        }
        if (content == null || content.isBlank()) {
            log.info("{}没有内容，跳过推送: userId={}", label, userId);
            return false;
        }
        log.info("{}内容:\n{}", label, content);
        return hasBot ? pushByBot(userId, content) : pushByWebhook(userId, content);
    }

    /** 走本地长连接服务（企微智能机器人）；连接可能被其他客户端顶掉，重试几次 */
    private boolean pushByBot(Long userId, String content) {
        for (int attempt = 1; attempt <= 3; attempt++) {
            try {
                String resp = client().post()
                        .uri(botEndpoint)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(Map.of("content", content))
                        .retrieve()
                        .body(String.class);
                JsonNode node = objectMapper.readTree(resp == null ? "{}" : resp);
                if (node.path("ok").asBoolean(false)) {
                    log.info("今日提醒已通过企微智能机器人推送: userId={}, chatid={}",
                            userId, node.path("chatid").asText(""));
                    return true;
                }
                String error = node.path("error").asText("");
                log.warn("企微智能机器人推送未成功（第 {} 次）: userId={}, err={}", attempt, userId, error);
            } catch (Exception e) {
                log.warn("企微智能机器人推送异常（第 {} 次）: userId={}, err={}", attempt, userId, e.getMessage());
            }
            try {
                Thread.sleep(2_000);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }

    /** 走群机器人 webhook（备用通道） */
    private boolean pushByWebhook(Long userId, String content) {
        try {
            String resp = client().post()
                    .uri(webhook)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("msgtype", "markdown", "markdown", Map.of("content", content)))
                    .retrieve()
                    .body(String.class);
            JsonNode node = objectMapper.readTree(resp == null ? "{}" : resp);
            int errcode = node.path("errcode").asInt(-1);
            if (errcode != 0) {
                log.warn("企微群机器人推送失败: userId={}, errcode={}, errmsg={}",
                        userId, errcode, node.path("errmsg").asText(""));
                return false;
            }
            log.info("今日提醒已推送到企微群: userId={}", userId);
            return true;
        } catch (Exception e) {
            log.warn("企微群机器人推送异常: userId={}, err={}", userId, e.getMessage());
            return false;
        }
    }

    private RestClient client() {
        if (restClient == null) {
            SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
            factory.setConnectTimeout(5_000);
            factory.setReadTimeout(10_000);
            restClient = RestClient.builder().requestFactory(factory).build();
        }
        return restClient;
    }
}
