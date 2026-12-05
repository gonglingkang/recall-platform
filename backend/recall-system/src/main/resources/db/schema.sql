-- =====================================================================
-- 待办系统建表脚本 (PRD 第 9 章 数据模型)
-- 数据库: MySQL 8.x   字符集: utf8mb4   引擎: InnoDB
-- 时间戳统一 UTC 存储(见 PRD 4.4)；日期字段精确到天。
-- 所有业务表均带 user_id 实现数据隔离(PRD 3.2)，并建相应索引(PRD 9.4 关键索引建议)。
-- =====================================================================

CREATE DATABASE IF NOT EXISTS `recall` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE `recall`;

-- ---------------------------------------------------------------------
-- 9.1 用户表 users
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `users`;
CREATE TABLE `users` (
    `id`                BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `username`          VARCHAR(20)  NOT NULL COMMENT '用户名，全局唯一',
    `email`             VARCHAR(128) NOT NULL COMMENT '邮箱，全局唯一',
    `password_hash`     VARCHAR(100) NOT NULL COMMENT '密码哈希(BCrypt)',
    `nickname`          VARCHAR(50)  DEFAULT NULL COMMENT '昵称',
    `timezone`          VARCHAR(40)  DEFAULT 'Asia/Shanghai' COMMENT '时区',
    `reminder_enabled`  TINYINT(1)   DEFAULT 1 COMMENT '提醒总开关',
    `created_at`        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间(UTC)',
    `updated_at`        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间(UTC)',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_username` (`username`),
    UNIQUE KEY `uk_email` (`email`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='用户表';

-- ---------------------------------------------------------------------
-- 9.2 分类表 categories（两层合并单表，用 parent_id 表达层级）
-- parent_id IS NULL = 大分类（第一层）；非空 = 子分类（第二层）。
-- 应用层控制最多 2 层；物理删除，无软删除字段。
-- color 仅大分类可用，子分类强制 NULL。
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `categories`;
CREATE TABLE `categories` (
    `id`         BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`    BIGINT      NOT NULL COMMENT '所属用户(数据隔离)',
    `parent_id`  BIGINT      DEFAULT NULL COMMENT '父分类ID;NULL=大分类,非空=子分类',
    `name`       VARCHAR(20) NOT NULL COMMENT '名称(同父下唯一)',
    `color`      VARCHAR(20) DEFAULT NULL COMMENT '颜色;仅大分类可用',
    `sort_order` INT         DEFAULT 0 COMMENT '排序',
    `created_at` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    -- 同父下同名唯一；用 generated column 把 parent_id 的 NULL 归一为 0，
    -- 否则 MySQL 多个 NULL 视为不冲突，无法保证"同用户下各大分类名唯一"
    `parent_key` BIGINT      AS (COALESCE(`parent_id`, 0)) STORED,
    UNIQUE KEY `uk_user_parent_name` (`user_id`, `parent_key`, `name`),
    KEY `idx_user_parent` (`user_id`, `parent_id`),
    KEY `idx_parent` (`parent_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='分类表(两层,合并子分类)';

-- ---------------------------------------------------------------------
-- 9.4 待办表 todos
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `todos`;
CREATE TABLE `todos` (
    `id`            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`       BIGINT       NOT NULL COMMENT '所属用户(数据隔离)',
    `title`         VARCHAR(100) NOT NULL COMMENT '标题',
    `note`          VARCHAR(2000) DEFAULT NULL COMMENT '备注',
    `category_id`   BIGINT       DEFAULT NULL COMMENT '分类ID(指向categories表任意层级节点)',
    `priority`      VARCHAR(10)  NOT NULL DEFAULT '1' COMMENT '优先级 0低/1中/2高',
    `status`        VARCHAR(10)  NOT NULL DEFAULT '0' COMMENT '状态 0待处理/1已完成',
    `done_at`       DATETIME     DEFAULT NULL COMMENT '完成时间(UTC),可空',
    `created_at`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    -- PRD 9.4 关键索引
    KEY `idx_user_status_created` (`user_id`, `status`, `created_at`),
    KEY `idx_user_category_status` (`user_id`, `category_id`, `status`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='待办表';

-- ---------------------------------------------------------------------
-- 周期待办模板表 todo_templates（定时任务按周期生成待办）
-- 完成门控：last_todo_id 指向最近生成的待办，其仍为待处理(0)时不生成下一条；
-- 待办被删除视为已处理，门控放开。next_date 由任务生成后推进到下一周期日。
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `todo_templates`;
CREATE TABLE `todo_templates` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`         BIGINT       NOT NULL COMMENT '所属用户(数据隔离)',
    `title`           VARCHAR(100) NOT NULL COMMENT '待办标题',
    `note`            VARCHAR(500) DEFAULT NULL COMMENT '备注',
    `category_id`     BIGINT       DEFAULT NULL COMMENT '分类ID',
    `priority`        VARCHAR(10)  NOT NULL DEFAULT '1' COMMENT '优先级 0低/1中/2高',
    `recurrence_type` VARCHAR(10)  NOT NULL COMMENT '周期类型 DAILY/WEEKLY/MONTHLY',
    `recurrence_value` VARCHAR(50) NOT NULL COMMENT 'WEEKLY:1-7(周一=1,逗号分隔);MONTHLY:1-31;DAILY:*',
    `recurrence_time` VARCHAR(5) NOT NULL DEFAULT '09:00' COMMENT '周期日内生成时间点 HH:mm',
    `enabled`         TINYINT      NOT NULL DEFAULT 1 COMMENT '是否启用 0停用/1启用',
    `next_date`       DATE         NOT NULL COMMENT '下次生成日期',
    `last_todo_id`    BIGINT       DEFAULT NULL COMMENT '最近生成的待办ID(完成门控)',
    `created_at`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_user_enabled` (`user_id`, `enabled`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='周期待办模板表';

-- ---------------------------------------------------------------------
-- 9.7 月团队冲刺表 sprint_items
-- 冲刺任务可关联多个关键成果 K（通过 sprint_key_results 关联表）；
-- 关联 K 后，K 状态变更会联动同步冲刺状态。
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `sprint_items`;
CREATE TABLE `sprint_items` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`         BIGINT       NOT NULL COMMENT '所属用户(数据隔离)',
    `month`           CHAR(7)      NOT NULL COMMENT '月份 YYYY-MM',
    `title`           VARCHAR(100) NOT NULL COMMENT '冲刺任务标题',
    `status`          VARCHAR(15)  NOT NULL DEFAULT '0' COMMENT '0未开始/1进行中/2已完成',
    `need_involved`   TINYINT(1)   DEFAULT 0 COMMENT '是否需我介入(需介入才可关联K)',
    `note`            VARCHAR(2000) DEFAULT NULL COMMENT '备注/说明',
    `created_at`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_user_month` (`user_id`, `month`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='月团队冲刺表';

-- ---------------------------------------------------------------------
-- 冲刺-关键成果关联表 sprint_key_results（多对多）
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `sprint_key_results`;
CREATE TABLE `sprint_key_results` (
    `id`             BIGINT   NOT NULL AUTO_INCREMENT COMMENT '主键',
    `sprint_id`      BIGINT   NOT NULL COMMENT '冲刺任务ID',
    `key_result_id`  BIGINT   NOT NULL COMMENT '关键成果ID',
    `created_at`     DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_sprint_kr` (`sprint_id`, `key_result_id`),
    KEY `idx_key_result` (`key_result_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='冲刺-关键成果关联表';

-- ---------------------------------------------------------------------
-- 月度绩效目标表 objectives（v2.0：替代旧 perf_categories/perf_items）
-- 目标 O：进度/状态/完成时间均由其下 key_results 派生计算，本表不存这些字段。
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `objectives`;
CREATE TABLE `objectives` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`     BIGINT       NOT NULL COMMENT '所属用户(数据隔离)',
    `month`       CHAR(7)      NOT NULL COMMENT '月份 YYYY-MM',
    `name`        VARCHAR(100) NOT NULL COMMENT '目标名称',
    `description` VARCHAR(2000) DEFAULT NULL COMMENT '目标描述',
    `created_at`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_user_month` (`user_id`, `month`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='月度绩效目标表';

-- ---------------------------------------------------------------------
-- 关键成果表 key_results（归属于目标 O）
-- complete_date 由后端管理：status→done 填当天，切回非done 清空。
-- cancel_reason 由后端管理：status→cancelled 填入，切回非cancelled 清空。
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `key_results`;
CREATE TABLE `key_results` (
    `id`                 BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`            BIGINT       NOT NULL COMMENT '所属用户(数据隔离)',
    `objective_id`       BIGINT       NOT NULL COMMENT '归属目标O',
    `name`               VARCHAR(100) NOT NULL COMMENT '关键成果名称',
    `description`        VARCHAR(2000) DEFAULT NULL COMMENT '描述',
    `status`             VARCHAR(15)  NOT NULL DEFAULT '0' COMMENT '状态 0未开始/1进行中/2已完成/3已取消',
    `plan_complete_date` DATE         DEFAULT NULL COMMENT '计划完成时间',
    `complete_date`      DATE         DEFAULT NULL COMMENT '实际完成时间(后端管理)',
    `cancel_reason`      VARCHAR(500) DEFAULT NULL COMMENT '取消原因(状态为已取消时填,后端管理)',
    `cancelled_at`       DATETIME     DEFAULT NULL COMMENT '取消时间(进入已取消时写,恢复时清空,后端管理)',
    `created_at`         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_user_objective_status` (`user_id`, `objective_id`, `status`),
    KEY `idx_objective` (`objective_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='关键成果表';

-- ---------------------------------------------------------------------
-- 关键成果成果记录 R 表（月度绩效 v2.1）
-- K 切换到「已完成」时由用户提交的成果记录，1:N，仅 content 文本。
-- 切回进行中/取消时保留 R；删 K 时级联物理删除 R。
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `key_result_records`;
CREATE TABLE `key_result_records` (
    `id`            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`       BIGINT       NOT NULL COMMENT '所属用户(数据隔离)',
    `key_result_id` BIGINT       NOT NULL COMMENT '归属关键成果K',
    `content`       VARCHAR(2000) NOT NULL COMMENT '成果记录内容',
    `created_at`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_key_result` (`key_result_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='关键成果成果记录R表';

-- ---------------------------------------------------------------------
-- 9.8 日报主表 daily_reports（日报 v1.0）
-- 一天一份日报，主表只记录日期；工作内容存 daily_report_items，关联待办存
-- daily_report_item_todos。report_date 不可为未来（后端校验）。
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `daily_reports`;
CREATE TABLE `daily_reports` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`     BIGINT       NOT NULL COMMENT '所属用户(数据隔离)',
    `report_date` DATE         NOT NULL COMMENT '日报日期(自然日,不可为未来)',
    `created_at`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    -- 一天一份：同用户同日期唯一
    UNIQUE KEY `uk_user_date` (`user_id`, `report_date`),
    KEY `idx_user_date` (`user_id`, `report_date`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='日报主表';

-- ---------------------------------------------------------------------
-- 日报工作内容项表 daily_report_items（归属于日报）
-- 全量覆盖编辑：保存日报时先删后插，排序按 id 升序（插入顺序）。
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `daily_report_items`;
CREATE TABLE `daily_report_items` (
    `id`         BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`    BIGINT        NOT NULL COMMENT '所属用户(数据隔离)',
    `report_id`  BIGINT        NOT NULL COMMENT '归属日报ID',
    `content`    VARCHAR(2000) NOT NULL COMMENT '工作内容',
    `progress`   INT           NOT NULL DEFAULT 0 COMMENT '进度百分比 0-100',
    `created_at` DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at` DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_report` (`report_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='日报工作内容项表';

-- ---------------------------------------------------------------------
-- 日报项-待办关联表 daily_report_item_todos（多对多）
-- 一条工作内容可关联 0~N 个待办；保存日报时随日报项全量覆盖。
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `daily_report_item_todos`;
CREATE TABLE `daily_report_item_todos` (
    `id`         BIGINT   NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`    BIGINT   NOT NULL COMMENT '所属用户(数据隔离)',
    `item_id`    BIGINT   NOT NULL COMMENT '日报项ID',
    `todo_id`    BIGINT   NOT NULL COMMENT '待办ID',
    `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    -- 同一日报项下同一待办不重复关联
    UNIQUE KEY `uk_item_todo` (`item_id`, `todo_id`),
    KEY `idx_todo` (`todo_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='日报项-待办关联表';

-- ---------------------------------------------------------------------
-- 日报请假记录表 daily_leave_records
-- 个人日报的请假纯记录（无审批流，审批以 OA 为准），一天一条，支持全天/半天。
-- 来源：用户手动录入，或由 OA 考勤的出勤状态自动识别；请假会驱动 OA「工时日填报」的请假行，
-- oa_synced_at 记录该天请假是否已成功写入 OA（为空则每日重试直到成功）。
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `daily_leave_records`;
CREATE TABLE `daily_leave_records` (
    `id`           BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`      BIGINT       NOT NULL COMMENT '所属用户(数据隔离)',
    `leave_date`   DATE         NOT NULL COMMENT '请假日期(自然日,不可为未来)',
    `leave_type`   TINYINT      NOT NULL COMMENT '请假类型: 1病假 2年假 3事假 4育儿假',
    `period`       TINYINT      NOT NULL COMMENT '请假时段: 1全天 2上午 3下午',
    `reason`       VARCHAR(500) DEFAULT NULL COMMENT '请假事由(选填,仅作查看记录)',
    `oa_synced_at` DATETIME     DEFAULT NULL COMMENT '该天请假成功写入OA工时的完成时间; NULL=尚未写入(每日重试直到成功)',
    `created_at`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    -- 一天一条：同用户同日期唯一
    UNIQUE KEY `uk_user_date` (`user_id`, `leave_date`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='日报请假记录表';

-- ---------------------------------------------------------------------
-- 需求表 requirements
-- 需求是需求文档/会议文档的归属载体，可 1:1 独占绑定一个关键成果 K。
-- 绑 K 时，讨论中/进行中/开发完成三态由 K 状态映射驱动；未绑 K 时手动维护。
-- 进入不涉及/验收完成/发布完成时自动解绑 K，之后 K 不再驱动。
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `requirements`;
CREATE TABLE `requirements` (
    `id`                 BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`            BIGINT        NOT NULL COMMENT '所属用户(数据隔离)',
    `title`              VARCHAR(200)  NOT NULL COMMENT '需求标题',
    `description`        VARCHAR(2000) DEFAULT NULL COMMENT '需求描述',
    `status`             VARCHAR(8)   NOT NULL DEFAULT '0' COMMENT '状态 0讨论中/1不涉及/2进行中/3开发完成/4验收完成/5发布完成',
    `key_result_id`      BIGINT        DEFAULT NULL COMMENT '绑定的关键成果K(1:1独占,可空)',
    `category_id`        BIGINT        DEFAULT NULL COMMENT '需求主分类ID(必选,业务层强制非空)',
    `sub_category_id`    BIGINT        DEFAULT NULL COMMENT '需求子分类ID(可选)',
    `first_demand_date`  DATE          NOT NULL COMMENT '首次需求时间',
    `dev_complete_date`  DATE          DEFAULT NULL COMMENT '开发完成日期(后端管理)',
    `acceptance_date`    DATE          DEFAULT NULL COMMENT '验收完成日期',
    `acceptance_person`  VARCHAR(100)  DEFAULT NULL COMMENT '验收人(姓名)',
    `release_date`       DATE          DEFAULT NULL COMMENT '发布完成日期',
    `cancel_reason`      VARCHAR(500)  DEFAULT NULL COMMENT '不涉及原因(状态为不涉及时填)',
    `created_at`         DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`         DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    -- 一个 K 可被多个需求绑定（1:N），普通索引便于按 K 反查需求
    KEY `idx_key_result` (`key_result_id`),
    KEY `idx_user_status` (`user_id`, `status`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='需求表';

-- ---------------------------------------------------------------------
-- 需求文档表 requirement_documents（仅外部链接，不存文件本体）
-- 一条需求可挂多个文档，type 区分原型设计/需求文档/会议纪要。
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `requirement_documents`;
CREATE TABLE `requirement_documents` (
    `id`              BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`         BIGINT        NOT NULL COMMENT '所属用户(数据隔离)',
    `requirement_id`  BIGINT        NULL COMMENT '归属需求ID(NULL=未绑定,在会议纪要池)',
    `meeting_id`      BIGINT        NULL COMMENT '关联的OA会议ID(会议纪要自动/手动关联)',
    `type`            VARCHAR(8)    NOT NULL COMMENT '文档类型 1原型设计/2需求文档/3会议纪要',
    `title`           VARCHAR(200)  NOT NULL COMMENT '文档标题',
    `url`             VARCHAR(2000) NOT NULL COMMENT '外部链接',
    `url_hash`        CHAR(64)      DEFAULT NULL COMMENT 'URL的SHA-256(去重与唯一索引用)',
    `document_date`   DATE          NOT NULL COMMENT '文档时间',
    `created_at`      DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`      DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    -- 同一用户同一类型同一链接只允许一条：重复推送走更新，不产生重复纪要
    UNIQUE KEY `uk_user_type_url_hash` (`user_id`, `type`, `url_hash`),
    KEY `idx_requirement` (`requirement_id`),
    KEY `idx_user_type_req` (`user_id`, `type`, `requirement_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='需求文档表(仅外部链接)';

-- ---------------------------------------------------------------------
-- 需求上线准备项表 requirement_preps（仅 开发完成/验收完成 状态可配置，可为空）
-- title=条目名（如 建表语句），content=详细内容（可空，贴 SQL/脚本说明）
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `requirement_preps`;
CREATE TABLE `requirement_preps` (
    `id`             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`        BIGINT       NOT NULL COMMENT '所属用户(数据隔离)',
    `requirement_id` BIGINT       NOT NULL COMMENT '归属需求ID',
    `title`          VARCHAR(100) NOT NULL COMMENT '准备项名称',
    `content`        TEXT         NULL COMMENT '详细内容(SQL/脚本说明等)',
    `done`           TINYINT      NOT NULL DEFAULT 0 COMMENT '是否完成 0未完成/1完成',
    `sort_order`     INT          NOT NULL DEFAULT 0 COMMENT '排序',
    `created_at`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_requirement` (`requirement_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='需求上线准备项表';

-- ---------------------------------------------------------------------
-- 需求分类表 requirement_categories（两级分类，单表 + parentId 表达层级）
-- 与待办分类(categories)完全独立。parentId 为 null=主分类，非空=子分类。
-- 删除规则：有子分类拒绝；有需求占用拒绝。不预置默认分类。
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `requirement_categories`;
CREATE TABLE `requirement_categories` (
    `id`         BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`    BIGINT      NOT NULL COMMENT '所属用户(数据隔离)',
    `parent_id`  BIGINT      DEFAULT NULL COMMENT '父分类ID;NULL=主分类,非空=子分类',
    `name`       VARCHAR(20) NOT NULL COMMENT '名称(同父下唯一)',
    `color`      VARCHAR(20) DEFAULT NULL COMMENT '颜色;仅主分类可用',
    `sort_order` INT         DEFAULT 0 COMMENT '排序',
    `created_at` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    -- 同父下同名唯一；用 generated column 把 parent_id 的 NULL 归一为 0
    `parent_key` BIGINT      AS (COALESCE(`parent_id`, 0)) STORED,
    UNIQUE KEY `uk_user_parent_name` (`user_id`, `parent_key`, `name`),
    KEY `idx_user_parent` (`user_id`, `parent_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='需求分类表(两级,单表+parentId)';

-- ---------------------------------------------------------------------
-- OA 对接配置表 oa_user_config（每人一份，日报同步到 OA 用）
-- 密码 AES-GCM 加密存储，密钥在应用配置 oa.crypto.key。
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `oa_user_config`;
CREATE TABLE `oa_user_config` (
    `id`                 BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`            BIGINT       NOT NULL COMMENT '所属用户(数据隔离)',
    `oa_base_url`        VARCHAR(200) NOT NULL DEFAULT 'https://erp.zoesoft.com.cn/seeyon' COMMENT 'OA 根地址',
    `username`           VARCHAR(100) NOT NULL COMMENT 'OA 登录账号',
    `password_cipher`    VARCHAR(500) NOT NULL COMMENT 'OA 登录密码(AES-GCM 密文,Base64)',
    `dev_project_name`   VARCHAR(200) NOT NULL COMMENT '研发项目名(项目组选择器匹配用)',
    `leave_project_name` VARCHAR(200) NOT NULL COMMENT '请假项目名(项目组选择器匹配用)',
    `auto_sync`          TINYINT      NOT NULL DEFAULT 0 COMMENT '日报保存后自动同步: 0关/1开',
    `created_at`         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_user_id` (`user_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='OA 对接配置表(每人一份)';

-- ---------------------------------------------------------------------
-- OA 同步日志表 oa_sync_logs（一次同步一条，按周幂等）
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `oa_sync_logs`;
CREATE TABLE `oa_sync_logs` (
    `id`          BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`     BIGINT        NOT NULL COMMENT '所属用户(数据隔离)',
    `week_start`  DATE          NOT NULL COMMENT '平台周起始(周一)',
    `trigger_type` TINYINT      NOT NULL COMMENT '触发方式: 1自动 2手动',
    `status`      TINYINT       NOT NULL COMMENT '状态: 1运行中 2成功 3失败',
    `step`        VARCHAR(50)   DEFAULT NULL COMMENT '执行到哪一步(失败定位用)',
    `error_msg`   VARCHAR(1000) DEFAULT NULL COMMENT '失败原因',
    `deadline`    DATETIME      DEFAULT NULL COMMENT 'OA工时提交截止时间(同步时从表单读取)',
    `oa_submitted` TINYINT      DEFAULT NULL COMMENT '同步时OA端该周工时是否已填报: 0否 1是',
    `start_time`  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '开始时间',
    `end_time`    DATETIME      DEFAULT NULL COMMENT '结束时间',
    `created_at`  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_user_week` (`user_id`, `week_start`),
    KEY `idx_user_status` (`user_id`, `status`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='OA 同步日志表';

-- ---------------------------------------------------------------------
-- OA 待开会议表 oa_meetings（每天从 OA 门户「待办工作」里的会议抓取一次）
-- 会议 = OA 待办里标签为「会议」的条目；按 OA 侧唯一标识去重，每次同步覆盖更新。
-- 会议开完会从 OA 待办消失，平台保留记录，页面默认只看未结束的。
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `oa_meetings`;
CREATE TABLE `oa_meetings` (
    `id`         BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`    BIGINT        NOT NULL COMMENT '所属用户(数据隔离)',
    `oa_key`     VARCHAR(200)  NOT NULL COMMENT 'OA侧唯一标识(待办事项ID;取不到时用 标题@开始时间)',
    `title`      VARCHAR(300)  NOT NULL COMMENT '会议主题',
    `start_time` DATETIME      NOT NULL COMMENT '开始时间',
    `end_time`   DATETIME      NOT NULL COMMENT '结束时间',
    `location`   VARCHAR(300)  DEFAULT NULL COMMENT '会议地点',
    `organizer`  VARCHAR(100)  DEFAULT NULL COMMENT '发起人',
    `host`       VARCHAR(100)  DEFAULT NULL COMMENT '主持人',
    `recorder`   VARCHAR(100)  DEFAULT NULL COMMENT '记录人',
    `attendees`  TEXT          DEFAULT NULL COMMENT '与会人员(换行分隔)',
    `status`     TINYINT       NOT NULL DEFAULT 0 COMMENT '会议状态: 0正常 1已取消',
    `todo_id`    BIGINT        DEFAULT NULL COMMENT '会议当天自动生成的待办ID',
    `category`   VARCHAR(100)  DEFAULT NULL COMMENT '会议分类',
    `content`    TEXT          DEFAULT NULL COMMENT '会议正文(详情页摘要,可含文档链接)',
    `doc_url`    VARCHAR(1000) DEFAULT NULL COMMENT '正文中的外部文档链接',
    `oa_url`     VARCHAR(1000) DEFAULT NULL COMMENT 'OA详情页链接(取得到时)',
    `synced_at`  DATETIME      DEFAULT NULL COMMENT '最近一次从OA同步的时间',
    `created_at` DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at` DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    -- 同一用户同一 OA 会议只存一条（重复同步覆盖更新）
    UNIQUE KEY `uk_user_key` (`user_id`, `oa_key`),
    KEY `idx_user_start` (`user_id`, `start_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='OA待开会议(每日同步)';

-- ---------------------------------------------------------------------
-- 考勤打卡记录表 daily_attendance_records（每日定时从 OA 考勤打卡记录抓取前一天）
-- 按 天存一条；clock_in/clock_out 为 OA 展示文本（HH:mm:ss），休息日为空。
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `daily_attendance_records`;
CREATE TABLE `daily_attendance_records` (
    `id`                BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`           BIGINT      NOT NULL COMMENT '所属用户(数据隔离)',
    `work_date`         DATE        NOT NULL COMMENT '考勤日期',
    `date_type`         VARCHAR(10) DEFAULT NULL COMMENT '日期类型: 工作日/休息日',
    `clock_in`          VARCHAR(10) DEFAULT NULL COMMENT '上班打卡时间 HH:mm:ss',
    `clock_out`         VARCHAR(10) DEFAULT NULL COMMENT '下班打卡时间 HH:mm:ss',
    `attendance_result` VARCHAR(10) DEFAULT NULL COMMENT '考勤结果: 正常/异常',
    `attendance_status` VARCHAR(100) DEFAULT NULL COMMENT '出勤状态: 正常出勤/迟到8分钟/缺勤7.50小时/育儿假…',
    `on_leave`          TINYINT     DEFAULT 0 COMMENT '当天是否请假: 0否 1是',
    `created_at`        DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`        DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_user_date` (`user_id`, `work_date`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='考勤打卡记录表(OA每日抓取)';

-- ---------------------------------------------------------------------
-- 法定节假日/补班配置表 holiday_configs（全局共享，无 user_id）
-- 首次访问某年时从 timor 节假日 API 拉取缓存入库；API 失败降级内置兜底表。
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `holiday_configs`;
CREATE TABLE `holiday_configs` (
    `id`          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    `year`         INT         NOT NULL COMMENT '年份',
    `holiday_date` DATE        NOT NULL COMMENT '日期',
    `type`         TINYINT     NOT NULL COMMENT '类型: 1法定节假日 2补班日',
    `name`         VARCHAR(50) DEFAULT NULL COMMENT '名称(如 中秋节/国庆节前补班)',
    `created_at`   DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`   DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_year_date` (`year`, `holiday_date`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='法定节假日/补班配置表(按年缓存,来源 timor API)';

-- ---------------------------------------------------------------------
-- 今日提醒表 reminders
-- 「今天要做什么」规则提醒：会议、待办、OA工时截止、日报未写、考勤异常等。
-- 打开页面时按规则生成，来源键保证同一天同一件事只提醒一次；关闭/忽略状态持久化。
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `reminders`;
CREATE TABLE `reminders` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`     BIGINT       NOT NULL COMMENT '所属用户(数据隔离)',
    `remind_date` DATE         NOT NULL COMMENT '提醒所属日期',
    `type`        VARCHAR(20)  NOT NULL COMMENT '类型: MEETING/TODO/OA_DEADLINE/DAILY_REPORT/ATTENDANCE',
    `source_key`  VARCHAR(200) NOT NULL COMMENT '来源键(同一天同一件事只提醒一次)',
    `title`       VARCHAR(300) NOT NULL COMMENT '提醒标题',
    `detail`      VARCHAR(500) DEFAULT NULL COMMENT '补充说明',
    `due_at`      DATETIME     DEFAULT NULL COMMENT '关联截止时间(排序用)',
    `level`       TINYINT      NOT NULL DEFAULT 1 COMMENT '级别: 0提示 1普通 2紧急',
    `status`      TINYINT      NOT NULL DEFAULT 0 COMMENT '状态: 0未读 1已读 2今日忽略 3完成',
    `created_at`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_user_date_key` (`user_id`, `remind_date`, `source_key`),
    KEY `idx_user_date` (`user_id`, `remind_date`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='今日提醒';

-- ---------------------------------------------------------------------
-- OA 绩效面谈自动填写记录表 oa_performance_interviews
-- 绩效面谈由行政统一发起（时间不固定），每天中午检查门户待办；
-- 找到后按详情里的「考核期」生成本期/下期内容，填入表单并只暂存待办，再企微通知。
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `oa_performance_interviews`;
CREATE TABLE `oa_performance_interviews` (
    `id`         BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`    BIGINT       NOT NULL COMMENT '所属用户(数据隔离)',
    `title`      VARCHAR(300) NOT NULL COMMENT 'OA待办标题(唯一标识)',
    `period`     VARCHAR(7)   DEFAULT NULL COMMENT '考核期 YYYY-MM(取自详情)',
    `status`     TINYINT      NOT NULL DEFAULT 0 COMMENT '状态: 0已发现 1已暂存 2失败',
    `content`    TEXT         DEFAULT NULL COMMENT '填写内容(四段)',
    `error_msg`  VARCHAR(1000) DEFAULT NULL COMMENT '失败原因',
    `filled_at`  DATETIME     DEFAULT NULL COMMENT '暂存完成时间',
    `created_at` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_user_title` (`user_id`, `title`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='OA绩效面谈自动填写记录';

-- ---------------------------------------------------------------------
-- 系统任务开关 system_task_states + 执行记录 task_run_logs
-- 「定时任务」页的系统任务分区：内置定时任务（考勤/会议/简报/绩效面谈/日报自动填写等）
-- 的启用开关与每次执行（自动/手动）结果，供页面展示「上次执行」与手动触发。
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `system_task_states`;
CREATE TABLE `system_task_states` (
    `id`         BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`    BIGINT      NOT NULL COMMENT '所属用户',
    `task_key`   VARCHAR(50) NOT NULL COMMENT '任务标识',
    `enabled`    TINYINT     NOT NULL DEFAULT 1 COMMENT '是否启用: 0停用 1启用',
    `created_at` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_user_task` (`user_id`, `task_key`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='系统任务开关';

DROP TABLE IF EXISTS `task_run_logs`;
CREATE TABLE `task_run_logs` (
    `id`           BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`      BIGINT       NOT NULL COMMENT '所属用户',
    `task_key`     VARCHAR(50)  NOT NULL COMMENT '任务标识',
    `trigger_type` TINYINT      NOT NULL COMMENT '触发方式: 1自动 2手动',
    `status`       TINYINT      NOT NULL COMMENT '状态: 1运行中 2成功 3失败',
    `message`      VARCHAR(1000) DEFAULT NULL COMMENT '结果摘要/失败原因',
    `started_at`   DATETIME     NOT NULL,
    `ended_at`     DATETIME     DEFAULT NULL,
    `created_at`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_user_task_started` (`user_id`, `task_key`, `started_at`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='系统任务执行记录';
