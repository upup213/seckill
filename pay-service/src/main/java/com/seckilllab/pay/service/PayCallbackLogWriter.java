package com.seckilllab.pay.service;

import com.seckilllab.common.id.SnowflakeIdGenerator;
import com.seckilllab.pay.entity.PayCallbackLog;
import com.seckilllab.pay.mapper.PayCallbackLogMapper;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * 回调日志独立事务写入：验签失败/金额不符等异常场景也要留下记录。
 */
@Slf4j
@Service
public class PayCallbackLogWriter {

    @Resource
    private PayCallbackLogMapper payCallbackLogMapper;
    @Resource
    private SnowflakeIdGenerator idGenerator;
    @Resource
    private Clock clock;

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void write(String callbackNo, String payNo, String rawBody, int result) {
        PayCallbackLog callbackLog = new PayCallbackLog();
        callbackLog.setId(idGenerator.nextId());
        callbackLog.setCallbackNo(callbackNo == null || callbackNo.isBlank()
                ? "UNKNOWN-" + UUID.randomUUID() : callbackNo);
        callbackLog.setPayNo(payNo == null ? "UNKNOWN" : payNo);
        callbackLog.setRaw(rawBody == null ? "" : rawBody);
        callbackLog.setResult(result);
        callbackLog.setCreatedAt(LocalDateTime.now(clock));
        try {
            payCallbackLogMapper.insert(callbackLog);
        } catch (DuplicateKeyException e) {
            log.debug("回调日志已存在，忽略重复写入 callbackNo={}", callbackNo);
        }
    }
}
