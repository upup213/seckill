-- 秒杀交易系统建表脚本（可重复执行）
CREATE DATABASE IF NOT EXISTS seckill DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
USE seckill;

-- 按依赖顺序倒序删除
DROP TABLE IF EXISTS idempotent_record;
DROP TABLE IF EXISTS pay_callback_log;
DROP TABLE IF EXISTS refund_order;
DROP TABLE IF EXISTS payment_order;
DROP TABLE IF EXISTS stock_op_log;
DROP TABLE IF EXISTS seckill_order;
DROP TABLE IF EXISTS seckill_request;
DROP TABLE IF EXISTS seckill_user_quota;
DROP TABLE IF EXISTS seckill_stock;
DROP TABLE IF EXISTS seckill_activity;
DROP TABLE IF EXISTS user_account;

-- 用户账户
CREATE TABLE user_account (
    id BIGINT NOT NULL COMMENT '用户ID',
    username VARCHAR(32) NOT NULL COMMENT '登录名',
    nickname VARCHAR(32) NOT NULL COMMENT '昵称',
    status TINYINT NOT NULL DEFAULT 0 COMMENT '0正常 1禁用',
    created_at DATETIME NOT NULL COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_username (username)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户账户表';

-- 秒杀活动
CREATE TABLE seckill_activity (
    id BIGINT NOT NULL COMMENT '活动ID',
    name VARCHAR(64) NOT NULL COMMENT '活动名称',
    start_at DATETIME NOT NULL COMMENT '开始时间',
    end_at DATETIME NOT NULL COMMENT '结束时间',
    status TINYINT NOT NULL DEFAULT 0 COMMENT '0未开始 1进行中 2已结束',
    total INT NOT NULL COMMENT '总库存',
    price DECIMAL(10,2) NOT NULL COMMENT '秒杀价',
    limit_per_user INT NOT NULL COMMENT '每人限购数量',
    created_at DATETIME NOT NULL COMMENT '创建时间',
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='秒杀活动表';

-- 活动库存
CREATE TABLE seckill_stock (
    id BIGINT NOT NULL COMMENT '库存ID',
    activity_id BIGINT NOT NULL COMMENT '活动ID',
    total INT NOT NULL COMMENT '总库存',
    available INT NOT NULL COMMENT '可用库存',
    sold INT NOT NULL DEFAULT 0 COMMENT '已售数量',
    updated_at DATETIME COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_activity (activity_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='秒杀库存表';

-- 用户限购额度
CREATE TABLE seckill_user_quota (
    id BIGINT NOT NULL COMMENT '额度ID',
    activity_id BIGINT NOT NULL COMMENT '活动ID',
    user_id BIGINT NOT NULL COMMENT '用户ID',
    bought INT NOT NULL DEFAULT 0 COMMENT '已购数量',
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_activity (activity_id, user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户限购额度表';

-- 秒杀请求
CREATE TABLE seckill_request (
    request_id VARCHAR(64) NOT NULL COMMENT '请求ID',
    user_id BIGINT NOT NULL COMMENT '用户ID',
    activity_id BIGINT NOT NULL COMMENT '活动ID',
    quantity INT NOT NULL COMMENT '购买数量',
    status TINYINT NOT NULL DEFAULT 0 COMMENT '0排队 1建单中 2成功 3失败',
    order_no VARCHAR(32) NULL COMMENT '订单号',
    fail_code VARCHAR(32) NULL COMMENT '失败码',
    fail_msg VARCHAR(128) NULL COMMENT '失败原因',
    created_at DATETIME NOT NULL COMMENT '创建时间',
    updated_at DATETIME NOT NULL COMMENT '更新时间',
    PRIMARY KEY (request_id),
    KEY idx_status_updated (status, updated_at),
    KEY idx_activity_status (activity_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='秒杀请求表';

-- 库存操作流水
CREATE TABLE stock_op_log (
    id BIGINT NOT NULL COMMENT '流水ID',
    activity_id BIGINT NOT NULL COMMENT '活动ID',
    user_id BIGINT NOT NULL COMMENT '用户ID',
    biz_no VARCHAR(64) NOT NULL COMMENT '业务号',
    op_type VARCHAR(16) NOT NULL COMMENT 'PRE_DECR/ROLLBACK/CONFIRM',
    qty INT NOT NULL COMMENT '操作数量',
    before_available INT NOT NULL COMMENT '操作前可用库存',
    after_available INT NOT NULL COMMENT '操作后可用库存',
    created_at DATETIME NOT NULL COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_biz_op (biz_no, op_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='库存操作流水表';

-- 秒杀订单
CREATE TABLE seckill_order (
    id BIGINT NOT NULL COMMENT '订单ID',
    order_no VARCHAR(32) NOT NULL COMMENT '订单号',
    request_id VARCHAR(64) NOT NULL COMMENT '秒杀请求ID',
    user_id BIGINT NOT NULL COMMENT '用户ID',
    activity_id BIGINT NOT NULL COMMENT '活动ID',
    quantity INT NOT NULL DEFAULT 1 COMMENT '购买数量',
    amount DECIMAL(10,2) NOT NULL COMMENT '订单金额',
    status TINYINT NOT NULL DEFAULT 0 COMMENT '0待支付 1已支付 2已发货 3已完成 4已关闭 5退款中 6已退款',
    pay_deadline DATETIME NOT NULL COMMENT '支付截止时间',
    paid_time DATETIME NULL COMMENT '支付时间',
    close_time DATETIME NULL COMMENT '关单时间',
    created_at DATETIME NOT NULL COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_order_no (order_no),
    UNIQUE KEY uk_request_id (request_id),
    KEY idx_user_activity (user_id, activity_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='秒杀订单表';

-- 支付单
CREATE TABLE payment_order (
    id BIGINT NOT NULL COMMENT '支付单ID',
    pay_no VARCHAR(32) NOT NULL COMMENT '支付单号',
    order_no VARCHAR(32) NOT NULL COMMENT '订单号',
    amount DECIMAL(10,2) NOT NULL COMMENT '支付金额',
    status TINYINT NOT NULL DEFAULT 0 COMMENT '0已创建 1支付中 2成功 3失败 4退款中 5已退款',
    created_at DATETIME NOT NULL COMMENT '创建时间',
    updated_at DATETIME NOT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_pay_no (pay_no),
    KEY idx_order_no (order_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='支付单表';

-- 退款单
CREATE TABLE refund_order (
    id BIGINT NOT NULL COMMENT '退款单ID',
    refund_no VARCHAR(32) NOT NULL COMMENT '退款单号',
    pay_no VARCHAR(32) NOT NULL COMMENT '支付单号',
    order_no VARCHAR(32) NOT NULL COMMENT '订单号',
    amount DECIMAL(10,2) NOT NULL COMMENT '退款金额',
    status TINYINT NOT NULL DEFAULT 0 COMMENT '0退款中 1成功 2失败',
    created_at DATETIME NOT NULL COMMENT '创建时间',
    updated_at DATETIME NOT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_refund_no (refund_no),
    UNIQUE KEY uk_refund_pay (pay_no),
    KEY idx_refund_order (order_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='退款单表';

-- 支付回调日志
CREATE TABLE pay_callback_log (
    id BIGINT NOT NULL COMMENT '回调日志ID',
    callback_no VARCHAR(64) NOT NULL COMMENT '回调流水号',
    pay_no VARCHAR(32) NOT NULL COMMENT '支付单号',
    raw TEXT NOT NULL COMMENT '回调原始报文',
    result TINYINT NOT NULL COMMENT '0成功 1重复 2验签失败 3金额不符',
    created_at DATETIME NOT NULL COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_callback_no (callback_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='支付回调日志表';

-- 幂等记录
CREATE TABLE idempotent_record (
    id BIGINT NOT NULL COMMENT '记录ID',
    biz_type VARCHAR(32) NOT NULL COMMENT '业务类型',
    biz_no VARCHAR(64) NOT NULL COMMENT '业务号',
    result TEXT NULL COMMENT '业务结果',
    created_at DATETIME NOT NULL COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_biz (biz_type, biz_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='幂等记录表';
