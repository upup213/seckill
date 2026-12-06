package com.seckilllab.seckill.api.dto;

import lombok.Data;

import java.util.Map;

/**
 * 重置结果摘要。
 */
@Data
public class ResetSummary {

    private Map<String, Integer> deletedTables;

    private boolean redisCleared;

    private boolean preheated;

    private String note;
}
