package com.seckilllab.seckill.api.dto;

import lombok.Data;

/**
 * 库存快照。
 */
@Data
public class StockSnapshot {

    private Integer total;

    private Integer available;

    private Integer sold;

    private Integer redisAvailable;
}
