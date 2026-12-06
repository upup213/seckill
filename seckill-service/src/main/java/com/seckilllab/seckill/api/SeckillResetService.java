package com.seckilllab.seckill.api;

import com.seckilllab.seckill.api.dto.ResetSummary;

/**
 * 数据重置能力（仅测试环境使用）。
 */
public interface SeckillResetService {

    ResetSummary reset();
}
