-- 初始化表结构 (H2 MySQL Mode)

CREATE TABLE IF NOT EXISTS `location` (
    `id` bigint NOT NULL AUTO_INCREMENT,
    `user_id` int NOT NULL DEFAULT 1,
    `name` varchar(255) NOT NULL,
    `address` varchar(255) NOT NULL,
    `city_code` int NOT NULL,
    `latitude` varchar(255) DEFAULT NULL,
    `longitude` varchar(255) NOT NULL,
    `deleted` tinyint(1) NOT NULL DEFAULT 0,
    `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`)
);

CREATE TABLE IF NOT EXISTS `monitor_config` (
    `id` int NOT NULL AUTO_INCREMENT,
    `type` varchar(50) NOT NULL,
    `user_id` int NOT NULL DEFAULT 1,
    `location_id` bigint DEFAULT NULL,
    `start_hour` int DEFAULT NULL,
    `end_hour` int DEFAULT NULL,
    `weeks` varchar(50) DEFAULT NULL,
    `cron` varchar(50) DEFAULT NULL,
    `interval_minutes` int DEFAULT NULL,
    `ext_config` text,
    `store_type` varchar(50) NOT NULL DEFAULT 'XC_MANJIAN',
    `status` varchar(20) DEFAULT 'ENABLE',
    `remark` varchar(500) DEFAULT NULL,
    `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
    `update_time` datetime DEFAULT CURRENT_TIMESTAMP,
    `deleted` tinyint(1) DEFAULT 0,
    PRIMARY KEY (`id`)
);

CREATE TABLE IF NOT EXISTS `store_pushed_history` (
    `id` bigint NOT NULL AUTO_INCREMENT,
    `batch_id` varchar(32) DEFAULT NULL,
    `user_id` int NOT NULL DEFAULT 1,
    `notify_config_id` int NOT NULL DEFAULT 0,
    `location_id` bigint DEFAULT NULL,
    `notify_type` varchar(32) NOT NULL,
    `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `name` varchar(255) NOT NULL,
    `uniq_id` varchar(100) NOT NULL,
    `store_type_enum` varchar(32) DEFAULT NULL,
    `rebate_condition_str` varchar(100) DEFAULT NULL,
    `promotion_id` varchar(100) DEFAULT NULL,
    `type` int DEFAULT NULL,
    `start_time` varchar(16) DEFAULT NULL,
    `end_time` varchar(16) DEFAULT NULL,
    `left_number` int DEFAULT NULL,
    `distance_str` varchar(32) DEFAULT NULL,
    `price` decimal(10, 2) DEFAULT NULL,
    `rebate_price` decimal(10, 2) DEFAULT NULL,
    `rebate_ratio` decimal(10, 2) DEFAULT NULL,
    `rebate_max` decimal(10, 2) DEFAULT NULL,
    `icon` varchar(500) DEFAULT NULL,
    PRIMARY KEY (`id`)
);

CREATE TABLE IF NOT EXISTS `task_exec_history` (
    `id` int NOT NULL AUTO_INCREMENT,
    `user_id` int NOT NULL DEFAULT 1,
    `notify_config_id` int NOT NULL DEFAULT 0,
    `notify_type` varchar(32) NOT NULL,
    `start_time` datetime NOT NULL,
    `end_time` datetime NOT NULL,
    `notify_store_count` int NOT NULL DEFAULT 0,
    `success` tinyint(1) NOT NULL DEFAULT 0,
    `remark` varchar(500) DEFAULT NULL,
    PRIMARY KEY (`id`)
);

CREATE TABLE IF NOT EXISTS `user` (
    `id` int NOT NULL AUTO_INCREMENT,
    `token` varchar(255) NOT NULL,
    `spt` varchar(255) DEFAULT '',
    `waimai_token` varchar(255) DEFAULT NULL,
    `xiaoxiao_token` varchar(500) DEFAULT NULL,
    PRIMARY KEY (`id`)
);

-- 登录 token 唯一约束：token 是唯一身份凭证（按 token 查用户），防脏数据/重复插入
ALTER TABLE `user` ADD CONSTRAINT IF NOT EXISTS `uk_user_token` UNIQUE (`token`);

-- 账号密码登录（2026-09-30 强制注册体系）：username/password_hash 可空——兼容老 SPT 注册账号
ALTER TABLE `user` ADD COLUMN IF NOT EXISTS `username` varchar(50) DEFAULT NULL;
ALTER TABLE `user` ADD COLUMN IF NOT EXISTS `password_hash` varchar(100) DEFAULT NULL;
ALTER TABLE `user` ADD CONSTRAINT IF NOT EXISTS `uk_user_username` UNIQUE (`username`);

CREATE TABLE IF NOT EXISTS `store_inventory_history` (
    `id` bigint NOT NULL AUTO_INCREMENT,
    `name` varchar(255) NOT NULL,
    `unique_id` varchar(100) NOT NULL,
    `sku_id` varchar(50) NOT NULL DEFAULT '',
    `sku_name` varchar(100) NOT NULL DEFAULT '',
    `inventory` int NOT NULL,
    `store_type` varchar(255) DEFAULT NULL,
    `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`)
);

CREATE TABLE IF NOT EXISTS `favorite_store` (
    `id` bigint NOT NULL AUTO_INCREMENT,
    `user_id` int NOT NULL DEFAULT 1,
    `location_id` bigint NOT NULL,
    `uniq_id` varchar(100) NOT NULL,
    `store_type` varchar(50) NOT NULL,
    `icon` varchar(500) DEFAULT NULL,
    `name` varchar(255) NOT NULL,
    `type` int DEFAULT NULL,
    `distance` varchar(32) DEFAULT NULL,
    `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `deleted` tinyint(1) NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`)
);

CREATE TABLE IF NOT EXISTS `message_batch_record` (
    `id` bigint NOT NULL AUTO_INCREMENT,
    `user_id` int NOT NULL DEFAULT 1,
    `batch_ids` varchar(500) NOT NULL,
    `spt` varchar(255) DEFAULT NULL,
    `success` tinyint(1) DEFAULT NULL,
    `error_msg` varchar(500) DEFAULT NULL,
    `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`)
);

CREATE TABLE IF NOT EXISTS `ignored_store` (
    `id` bigint NOT NULL AUTO_INCREMENT,
    `user_id` int NOT NULL DEFAULT 1,
    `uniq_id` varchar(100) NOT NULL,
    `name` varchar(255) DEFAULT NULL,
    `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`)
);

-- 初始化默认本地用户（仅当用户表不存在 id=1 时插入，避免重启覆盖已升级的用户凭据）
INSERT INTO `user` (`id`, `token`, `spt`, `waimai_token`) SELECT 1, 'default_local_token', 'local_spt', NULL WHERE NOT EXISTS (SELECT 1 FROM `user` WHERE `id` = 1);

-- ============================================================
-- 增量迁移：老库（backend/data/xiaocan）中已存在的表不会被
-- CREATE TABLE IF NOT EXISTS 更新，这里幂等补列。
-- ============================================================
ALTER TABLE `monitor_config` ADD COLUMN IF NOT EXISTS `interval_minutes` int DEFAULT NULL;

-- 消息批次发送结果：原先"通知历史有数据"并不代表"微信推送成功"（推送失败只写日志），
-- 导致"监控跑了、收不到微信"无从排查。这里补上发送方、结果与失败原因。
-- success 允许为 NULL：老记录无法追溯，界面按"未知"展示，不要伪造成成功或失败。
ALTER TABLE `message_batch_record` ADD COLUMN IF NOT EXISTS `spt` varchar(255) DEFAULT NULL;
ALTER TABLE `message_batch_record` ADD COLUMN IF NOT EXISTS `success` tinyint(1) DEFAULT NULL;
ALTER TABLE `message_batch_record` ADD COLUMN IF NOT EXISTS `error_msg` varchar(500) DEFAULT NULL;

-- 晓晓优选登录 token (xx-token)
ALTER TABLE `user` ADD COLUMN IF NOT EXISTS `xiaoxiao_token` varchar(500) DEFAULT NULL;

-- 任务执行日志备注字段扩容防溢出
ALTER TABLE `task_exec_history` ALTER COLUMN `remark` varchar(2000);

-- 推送历史起止时段时间段字段扩容，防止复合时段字符串溢出
ALTER TABLE `store_pushed_history` ALTER COLUMN `start_time` varchar(64);
ALTER TABLE `store_pushed_history` ALTER COLUMN `end_time` varchar(64);

-- ============================================================
-- 二级索引（2026-09-26）：此前只有主键索引，而下面这些查询条件
-- 都落在增长最快的表上（每次列表/搜索/监控都会批量写库存历史），
-- 全表扫描会随时间明显变慢。CREATE INDEX IF NOT EXISTS 幂等。
-- ============================================================
-- 门店库存历史：按门店查当天记录（放单规律/折线图）+ 定期清理 + 本地快照重建 + 收藏守护按门店/类型/时间倒序查询
CREATE INDEX IF NOT EXISTS `idx_inv_unique_id` ON `store_inventory_history` (`unique_id`);
CREATE INDEX IF NOT EXISTS `idx_inv_create_time` ON `store_inventory_history` (`create_time`);
CREATE INDEX IF NOT EXISTS `idx_inv_type_time` ON `store_inventory_history` (`store_type`, `create_time`);
CREATE INDEX IF NOT EXISTS `idx_inv_uniq_type_time` ON `store_inventory_history` (`unique_id`, `store_type`, `create_time`);
-- 门店推送历史：防骚扰去重按 配置+门店 查、叠加分析按 地址+时间 查、重启补发按 batch_id 查
CREATE INDEX IF NOT EXISTS `idx_push_cfg_uniq` ON `store_pushed_history` (`notify_config_id`, `uniq_id`);
CREATE INDEX IF NOT EXISTS `idx_push_loc_time` ON `store_pushed_history` (`location_id`, `create_time`);
CREATE INDEX IF NOT EXISTS `idx_push_batch_id` ON `store_pushed_history` (`batch_id`);
-- 任务执行历史：执行间隔判断按 配置+时间 取最近一次
CREATE INDEX IF NOT EXISTS `idx_taskexec_cfg_start` ON `task_exec_history` (`notify_config_id`, `start_time`);
-- 消息批次：按用户查最近一次推送状态、补发按时间扫滞留记录
CREATE INDEX IF NOT EXISTS `idx_msg_user` ON `message_batch_record` (`user_id`);
CREATE INDEX IF NOT EXISTS `idx_msg_create_time` ON `message_batch_record` (`create_time`);
-- 忽略名单：过滤按 用户 查、管理界面按 用户 倒序查；唯一索引防重复屏蔽
CREATE INDEX IF NOT EXISTS `idx_ignored_user` ON `ignored_store` (`user_id`);
ALTER TABLE `ignored_store` ADD CONSTRAINT IF NOT EXISTS `uk_ignored_user_uniq` UNIQUE (`user_id`, `uniq_id`);

-- 扩容库存历史表 sku_id 与 unique_id 长度（晓晓优选等复合任务ID可达85+字符，原 varchar(50) 会报 Value too long）
ALTER TABLE `store_inventory_history` ALTER COLUMN `sku_id` varchar(255) NOT NULL DEFAULT '';
ALTER TABLE `store_inventory_history` ALTER COLUMN `unique_id` varchar(255) NOT NULL;

-- ============================================================
-- 库存快照加位置归属（2026-10-27 跨城市串店事故根治）
-- ------------------------------------------------------------
-- 事故现象：泰州（city_code=321200）的首页列表与叠加页出现广州门店
--   「合德记顺德双皮奶（车陂南店）」「合德记（员村棠石路店）」
--   「蹄花世家（棠东店）」「平安堂凉茶（黄村店）」等，
--   并且带着「1.9km / 2.4km」这种以广州为原点计算的距离，看起来完全合理。
--
-- 根因：store_inventory_history 是全平台所有城市共用的一张表，原本没有任何
--   位置字段。快照池只能靠「该 uniqId 在某个 location 的推送历史里出现过」
--   反推归属（validUniqIds 白名单），而多地址用户的同一 uniqId 会同时出现在
--   多个 location 的历史里（泰州 1 / 广州 91 / 惠州 112 三处都有），
--   白名单于是把广州的库存当成了泰州的，且推送历史本身被污染后还会自我强化。
--
-- 根治：写入时强制带 city_code + location_id，读取时直接按归属过滤，
--   不再做任何启发式反推。
-- ============================================================
ALTER TABLE `store_inventory_history` ADD COLUMN IF NOT EXISTS `city_code` int DEFAULT NULL;
ALTER TABLE `store_inventory_history` ADD COLUMN IF NOT EXISTS `location_id` bigint DEFAULT NULL;
CREATE INDEX IF NOT EXISTS `idx_inv_city_time` ON `store_inventory_history` (`city_code`, `create_time`);
CREATE INDEX IF NOT EXISTS `idx_inv_loc_time` ON `store_inventory_history` (`location_id`, `create_time`);

-- 历史行回填：老数据没有归属字段，无法可靠判定城市，保持 NULL 即可。
-- 读取侧对 city_code IS NULL 的行一律不采纳（宁可兜底数据少，也不能串城市）。
-- 无需 UPDATE：旧行 city_code 为 NULL 会被 `eq(city_code, ?)` 天然排除。

-- 注：叠加套利历史行中"时段被写成范围串"的脏数据（start_time 形如 '10:00-23:59'、
-- end_time 形如 '10:00-23:59-00:00-23:59'）由启动迁移器
-- io.github.xiaocan.tasks.HistoryTimeFieldMigration 修正。
-- 不用 SQL 的原因：SUBSTRING_INDEX 是 MySQL 方言，本项目默认跑 H2，
-- schema.sql 必须两边都能执行；而这段拆分逻辑与 StackRebateCalculator.splitTimeRange
-- 的口径必须完全一致，放 Java 里才能复用同一份实现、并做单测。

