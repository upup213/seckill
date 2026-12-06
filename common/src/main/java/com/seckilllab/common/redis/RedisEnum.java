package com.seckilllab.common.redis;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public enum RedisEnum {
    SK_STOCK_KEY("sk:{%s}:stock"),//库存
    SK_META_KEY("sk:{%s}:meta"),//活动元数据
    SK_QUOTA_KEY("sk:{%s}:quota"),//用户已购
    SK_REQ_KEY("sk:{%s}:req:%s"); //请求

    private final String key;
}
