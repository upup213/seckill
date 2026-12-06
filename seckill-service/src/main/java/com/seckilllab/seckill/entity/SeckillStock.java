package com.seckilllab.seckill.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 活动库存。
 */
@Data
@TableName("seckill_stock")
public class SeckillStock {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long activityId;

    private Integer total;

    private Integer available;

    private Integer sold;

    private LocalDateTime updatedAt;
}
