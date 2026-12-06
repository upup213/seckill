package com.seckilllab.bootstrap.controller;

import com.seckilllab.bootstrap.controller.dto.ExperimentRequest;
import com.seckilllab.bootstrap.controller.dto.FaultToggleRequest;
import com.seckilllab.common.exception.BizException;
import com.seckilllab.common.experiment.ExperimentConfig;
import com.seckilllab.common.experiment.ExperimentConfigHolder;
import com.seckilllab.common.experiment.SeckillMode;
import com.seckilllab.common.fault.FaultInjector;
import com.seckilllab.common.result.ErrorCode;
import com.seckilllab.common.result.Result;
import com.seckilllab.pay.api.ReconcileService;
import com.seckilllab.pay.api.dto.ReconcileReport;
import com.seckilllab.seckill.api.SeckillResetService;
import com.seckilllab.seckill.api.SeckillService;
import com.seckilllab.seckill.api.dto.ResetSummary;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 管理端入口（仅测试环境开启）。
 */
@RestController
@RequestMapping("/api/admin")
@ConditionalOnProperty(prefix = "seckill.admin", name = "enabled", havingValue = "true")
public class AdminController {

    private static final Pattern DELAY_PATTERN = Pattern.compile("^(\\d+)(s|m|h)$");

    private final SeckillService seckillService;
    private final ReconcileService reconcileService;
    private final FaultInjector faultInjector;
    private final ExperimentConfigHolder experimentConfigHolder;
    private final SeckillResetService seckillResetService;

    public AdminController(SeckillService seckillService,
                           ReconcileService reconcileService,
                           FaultInjector faultInjector,
                           ExperimentConfigHolder experimentConfigHolder,
                           SeckillResetService seckillResetService) {
        this.seckillService = seckillService;
        this.reconcileService = reconcileService;
        this.faultInjector = faultInjector;
        this.experimentConfigHolder = experimentConfigHolder;
        this.seckillResetService = seckillResetService;
    }

    @PostMapping("/activity/{id}/preheat")
    public Result<Void> preheat(@PathVariable long id) {
        seckillService.preheat(id);
        return Result.ok();
    }

    @GetMapping("/reconcile")
    public Result<ReconcileReport> reconcile(@RequestParam long activityId) {
        return Result.ok(reconcileService.reconcile(activityId));
    }

    /**
     * 测试用校准：无在途请求时按 DB 重建 Redis 库存与额度。
     */
    @PostMapping("/reconcile/repair")
    public Result<ReconcileReport> repairReconcile(@RequestParam long activityId) {
        return Result.ok(reconcileService.repair(activityId));
    }

    @PostMapping("/fault")
    public Result<Map<String, Boolean>> fault(@RequestBody(required = false) FaultToggleRequest request) {
        if (request == null || request.getName() == null || request.getName().isBlank()) {
            return Result.ok(faultInjector.snapshot());
        }
        faultInjector.set(request.getName(), request.getEnabled() != null && request.getEnabled());
        return Result.ok(faultInjector.snapshot());
    }

    @PostMapping("/experiment")
    public Result<Map<String, Object>> experiment(@RequestBody ExperimentRequest request) {
        ExperimentConfig current = experimentConfigHolder.current();
        SeckillMode mode = current.getMode();
        if (request.getMode() != null && !request.getMode().isBlank()) {
            String rawMode = request.getMode().trim().toUpperCase(Locale.ROOT);
            try {
                mode = SeckillMode.valueOf(rawMode);
            } catch (IllegalArgumentException e) {
                throw new BizException(ErrorCode.PARAM_INVALID, "mode 只能是 SYNC 或 ASYNC");
            }
        }
        boolean precheckEnabled = request.getPrecheckEnabled() != null
                ? request.getPrecheckEnabled() : current.isPrecheckEnabled();
        Duration closeDelay = current.getCloseDelay();
        if (request.getCloseDelay() != null && !request.getCloseDelay().isBlank()) {
            closeDelay = parseDelay(request.getCloseDelay().trim());
        }
        experimentConfigHolder.update(new ExperimentConfig(mode, precheckEnabled, closeDelay));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("mode", mode.toString());
        result.put("precheckEnabled", String.valueOf(precheckEnabled));
        result.put("closeDelay", closeDelay.toString());
        return Result.ok(result);
    }

    @PostMapping("/experiment/reset")
    public Result<ResetSummary> reset() {
        return Result.ok(seckillResetService.reset());
    }

    private Duration parseDelay(String value) {
        Matcher matcher = DELAY_PATTERN.matcher(value);
        if (!matcher.matches()) {
            throw new BizException(ErrorCode.PARAM_INVALID, "closeDelay 格式非法，应为 10s/15m/1h");
        }
        long amount = Long.parseLong(matcher.group(1));
        return switch (matcher.group(2)) {
            case "s" -> Duration.ofSeconds(amount);
            case "m" -> Duration.ofMinutes(amount);
            default -> Duration.ofHours(amount);
        };
    }
}
