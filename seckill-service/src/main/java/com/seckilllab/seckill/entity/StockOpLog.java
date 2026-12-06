package com.seckilllab.seckill.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 库存操作流水。
 */
@Data
@TableName("stock_op_log")
public class StockOpLog {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long activityId;

    private Long userId;

    private String bizNo;

    private String opType;

    private Integer qty;

    private Integer beforeAvailable;

    private Integer afterAvailable;

    private LocalDateTime createdAt;
}
