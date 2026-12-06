package com.seckilllab.bootstrap.controller;

import com.seckilllab.bootstrap.controller.dto.SubmitOrderRequest;
import com.seckilllab.common.exception.BizException;
import com.seckilllab.common.experiment.ExperimentConfigHolder;
import com.seckilllab.common.experiment.SeckillMode;
import com.seckilllab.common.result.ErrorCode;
import com.seckilllab.common.result.Result;
import com.seckilllab.common.web.UserContext;
import com.seckilllab.seckill.api.SeckillService;
import com.seckilllab.seckill.api.dto.SeckillRequestView;
import com.seckilllab.seckill.api.dto.SeckillSubmitResult;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 秒杀入口。
 */
@RestController
@RequestMapping("/api/seckill")
public class SeckillController {

    private final SeckillService seckillService;
    private final ExperimentConfigHolder experimentConfigHolder;

    public SeckillController(SeckillService seckillService, ExperimentConfigHolder experimentConfigHolder) {
        this.seckillService = seckillService;
        this.experimentConfigHolder = experimentConfigHolder;
    }

    @PostMapping("/orders")
    public ResponseEntity<Result<SeckillSubmitResult>> submit(
            @Valid @RequestBody SubmitOrderRequest body,
            @RequestHeader(value = "X-Request-Id", required = false) String requestIdHeader) {
        long userId = UserContext.requireUserId();
        String requestId = requestIdHeader;
        if (requestId == null || requestId.isBlank()) {
            requestId = body.getRequestId();
        }
        if (requestId == null || requestId.isBlank()) {
            throw new BizException(ErrorCode.PARAM_INVALID, "缺少 X-Request-Id");
        }
        // request_id 在 seckill_request / seckill_order 中均为 varchar(64)，入口必须先校验，
        // 否则超长会触发数据库字段溢出，被兜底异常处理器转成 500
        if (requestId.length() > 64) {
            throw new BizException(ErrorCode.PARAM_INVALID, "X-Request-Id 长度不能超过 64");
        }
        SeckillSubmitResult result = seckillService.submit(userId, body.getActivityId(), body.getQuantity(), requestId);
        HttpStatus status = experimentConfigHolder.current().getMode() == SeckillMode.ASYNC
                ? HttpStatus.ACCEPTED : HttpStatus.OK;
        return ResponseEntity.status(status).body(Result.ok(result));
    }

    @GetMapping("/requests/{requestId}")
    public Result<SeckillRequestView> queryRequest(@PathVariable String requestId) {
        long userId = UserContext.requireUserId();
        return Result.ok(seckillService.queryRequest(userId, requestId));
    }
}
