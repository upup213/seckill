package com.seckilllab.pay.service;

import com.seckilllab.common.id.SnowflakeIdGenerator;
import com.seckilllab.common.idempotent.IdempotentRecord;
import com.seckilllab.common.idempotent.IdempotentRecordMapper;
import com.seckilllab.pay.entity.PayCallbackLog;
import com.seckilllab.pay.mapper.PayCallbackLogMapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;

/**
 * 回调成功处理事务：回调日志、幂等记录、支付成功推进必须在同一事务内。
 */
@Service
public class PayCallbackTxService {

    private static final String BIZ_TYPE_CALLBACK = "PAY_CALLBACK";

    @Resource
    private PaySuccessService paySuccessService;
    @Resource
    private PayCallbackLogMapper payCallbackLogMapper;
    @Resource
    private IdempotentRecordMapper idempotentRecordMapper;
    @Resource
    private SnowflakeIdGenerator idGenerator;
    @Resource
    private Clock clock;

    /**
     * 返回 false 表示支付单已被处理（重复回调），事务不产生任何写入。
     */
    @Transactional(rollbackFor = Exception.class)
    public boolean process(String payNo, String callbackNo, String rawBody) {
        if (!paySuccessService.markPaid(payNo)) {
            return false;
        }
        LocalDateTime now = LocalDateTime.now(clock);

        PayCallbackLog log = new PayCallbackLog();
        log.setId(idGenerator.nextId());
        log.setCallbackNo(callbackNo);
        log.setPayNo(payNo);
        log.setRaw(rawBody);
        log.setResult(0);
        log.setCreatedAt(now);
        payCallbackLogMapper.insert(log);

        IdempotentRecord record = new IdempotentRecord();
        record.setId(idGenerator.nextId());
        record.setBizType(BIZ_TYPE_CALLBACK);
        record.setBizNo(callbackNo);
        record.setResult("SUCCESS");
        record.setCreatedAt(now);
        idempotentRecordMapper.insert(record);
        return true;
    }
}
