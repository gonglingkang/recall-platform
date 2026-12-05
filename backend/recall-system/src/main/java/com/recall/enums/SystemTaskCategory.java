package com.recall.enums;

import lombok.Getter;

/**
 * 系统任务分类（「定时任务」页按来源分组展示）。
 *
 * @author recall
 */
@Getter
public enum SystemTaskCategory {

    /** OA 相关：登录 OA 抓取/填写 */
    OA("OA"),
    /** 企微相关：推送到企业微信 */
    WECOM("企微"),
    /** 平台内部：日报、待办等自有能力 */
    SYSTEM("系统");

    private final String title;

    SystemTaskCategory(String title) {
        this.title = title;
    }
}
