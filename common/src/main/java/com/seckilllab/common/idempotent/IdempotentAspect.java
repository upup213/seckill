package com.seckilllab.common.idempotent;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seckilllab.common.exception.BizException;
import com.seckilllab.common.id.SnowflakeIdGenerator;
import com.seckilllab.common.result.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.expression.Expression;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.lang.reflect.Method;
import java.time.Clock;
import java.time.LocalDateTime;

/**
 * 幂等切面：在独立事务中写入唯一记录，重复则拒绝。
 */
@Slf4j
@Aspect
@Component
@Order(1)
public class IdempotentAspect {

    private final IdempotentRecordMapper mapper;
    private final SnowflakeIdGenerator idGenerator;
    private final Clock clock;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;
    private final ExpressionParser parser = new SpelExpressionParser();

    public IdempotentAspect(IdempotentRecordMapper mapper,
                            SnowflakeIdGenerator idGenerator,
                            Clock clock,
                            ObjectMapper objectMapper,
                            PlatformTransactionManager transactionManager) {
        this.mapper = mapper;
        this.idGenerator = idGenerator;
        this.clock = clock;
        this.objectMapper = objectMapper;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.transactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Around("@annotation(idempotent)")
    public Object around(ProceedingJoinPoint joinPoint, Idempotent idempotent) throws Throwable {
        MethodSignature signature = (MethodSignature) joinPoint.getSignature();
        String[] parameterNames = signature.getParameterNames();
        if (parameterNames == null || parameterNames.length != joinPoint.getArgs().length) {
            throw new BizException(ErrorCode.PARAM_INVALID, "无法解析方法参数名");
        }
        Object[] args = joinPoint.getArgs();
        StandardEvaluationContext context = new StandardEvaluationContext();
        for (int i = 0; i < parameterNames.length; i++) {
            context.setVariable(parameterNames[i], args[i]);
        }
        Object bizNoValue;
        try {
            Expression expression = parser.parseExpression(idempotent.bizNo());
            bizNoValue = expression.getValue(context);
        } catch (Exception e) {
            throw new BizException(ErrorCode.PARAM_INVALID, "幂等表达式解析失败: " + idempotent.bizNo());
        }
        String bizNo = bizNoValue == null ? null : String.valueOf(bizNoValue);
        if (bizNo == null || bizNo.isBlank()) {
            throw new BizException(ErrorCode.PARAM_INVALID, "幂等业务号不能为空");
        }

        IdempotentRecord record = new IdempotentRecord();
        record.setId(idGenerator.nextId());
        record.setBizType(idempotent.bizType());
        record.setBizNo(bizNo);
        record.setCreatedAt(LocalDateTime.now(clock));

        try {
            transactionTemplate.executeWithoutResult(status -> mapper.insert(record));
        } catch (DataIntegrityViolationException e) {
            return replay(idempotent, bizNo, signature);
        }

        Object result = joinPoint.proceed();
        saveResult(record, result);
        return result;
    }

    /**
     * 重复请求：已有结果快照则直接回放，否则按重复请求拒绝。
     */
    private Object replay(Idempotent idempotent, String bizNo, MethodSignature signature) {
        IdempotentRecord existing = mapper.selectOne(new LambdaQueryWrapper<IdempotentRecord>()
                .eq(IdempotentRecord::getBizType, idempotent.bizType())
                .eq(IdempotentRecord::getBizNo, bizNo));
        if (existing == null || existing.getResult() == null) {
            throw new BizException(ErrorCode.DUPLICATE_REQUEST,
                    "重复请求: " + idempotent.bizType() + "/" + bizNo);
        }
        Method method = signature.getMethod();
        if (method.getReturnType() == Void.TYPE) {
            return null;
        }
        try {
            return objectMapper.readValue(existing.getResult(), method.getReturnType());
        } catch (JsonProcessingException e) {
            throw new BizException(ErrorCode.DUPLICATE_REQUEST,
                    "重复请求: " + idempotent.bizType() + "/" + bizNo);
        }
    }

    private void saveResult(IdempotentRecord record, Object result) {
        try {
            record.setResult(objectMapper.writeValueAsString(result));
        } catch (JsonProcessingException e) {
            log.warn("幂等结果序列化失败 bizType={} bizNo={}", record.getBizType(), record.getBizNo(), e);
            return;
        }
        transactionTemplate.executeWithoutResult(status -> mapper.updateById(record));
    }
}
