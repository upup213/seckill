package com.seckilllab.pay.service;

import com.seckilllab.common.experiment.ExperimentConfigHolder;
import com.seckilllab.order.api.OrderService;
import com.seckilllab.order.api.dto.OrderStats;
import com.seckilllab.pay.api.ReconcileService;
import com.seckilllab.pay.api.dto.ReconcileReport;
import com.seckilllab.seckill.api.SeckillQuotaService;
import com.seckilllab.seckill.api.SeckillService;
import com.seckilllab.seckill.api.StockQueryService;
import com.seckilllab.seckill.api.dto.StockSnapshot;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 四方对账：Redis 余量 / DB 余量 / 订单 / 库存流水，并做守恒与口径差异分析。
 */
@Service
public class DefaultReconcileService implements ReconcileService {

    private static final String PRE_DECR = "PRE_DECR";
    private static final String ROLLBACK = "ROLLBACK";
    private static final String CONFIRM = "CONFIRM";

    private final StockQueryService stockQueryService;
    private final OrderService orderService;
    private final SeckillService seckillService;
    private final SeckillQuotaService seckillQuotaService;
    private final ExperimentConfigHolder experimentConfigHolder;

    public DefaultReconcileService(StockQueryService stockQueryService,
                                   OrderService orderService,
                                   SeckillService seckillService,
                                   SeckillQuotaService seckillQuotaService,
                                   ExperimentConfigHolder experimentConfigHolder) {
        this.stockQueryService = stockQueryService;
        this.orderService = orderService;
        this.seckillService = seckillService;
        this.seckillQuotaService = seckillQuotaService;
        this.experimentConfigHolder = experimentConfigHolder;
    }

    /**
     * 测试用校准：无在途请求时按 DB 重建 Redis 库存与用户额度，然后重新对账。
     */
    @Override
    public ReconcileReport repair(long activityId) {
        seckillService.preheat(activityId);
        seckillQuotaService.rebuildCache(activityId);
        return reconcile(activityId);
    }

    @Override
    public ReconcileReport reconcile(long activityId) {
        StockSnapshot stock = stockQueryService.stock(activityId);
        OrderStats orderStats = orderService.statsByActivity(activityId);

        long preDecrCount = stockQueryService.countOps(activityId, PRE_DECR);
        long rollbackCount = stockQueryService.countOps(activityId, ROLLBACK);
        long confirmCount = stockQueryService.countOps(activityId, CONFIRM);
        long preDecrQty = stockQueryService.sumOps(activityId, PRE_DECR);
        long rollbackQty = stockQueryService.sumOps(activityId, ROLLBACK);
        long confirmQty = stockQueryService.sumOps(activityId, CONFIRM);
        long pendingCount = stockQueryService.countPendingRequests(activityId);
        long pendingQty = stockQueryService.sumPendingRequestQuantity(activityId);

        Integer redisAvailable = stock.getRedisAvailable();
        Integer dbAvailable = stock.getAvailable();
        Integer dbTotal = stock.getTotal();
        Integer dbSold = stock.getSold();
        boolean precheckEnabled = experimentConfigHolder.current().isPrecheckEnabled();

        Map<String, Long> differences = new LinkedHashMap<>();
        long stockConserved = 0L;
        if (dbTotal != null && dbAvailable != null && dbSold != null) {
            stockConserved = (long) dbTotal - ((long) dbAvailable + dbSold);
        }
        differences.put("stockConserved", stockConserved);

        long soldMinusFlow = 0L;
        if (dbSold != null) {
            // 支付成功不退库存，关单才回补：sold = PRE_DECR 数量 - ROLLBACK 数量
            soldMinusFlow = (long) dbSold - (preDecrQty - rollbackQty);
        }
        differences.put("soldMinusPreDecrPlusRollback", soldMinusFlow);
        differences.put("preDecrQtyMinusOrderQty", preDecrQty - orderStats.getTotalQuantity());
        differences.put("rollbackQtyMinusClosedQty", rollbackQty - orderStats.getClosedQuantity());
        differences.put("confirmQtyMinusPaidQty", confirmQty - orderStats.getPaidQuantity());
        differences.put("preDecrCountMinusOrderCount", preDecrCount - orderStats.getTotalCount());

        Long redisMinusDb = null;
        Long redisMinusExpected = null;
        if (redisAvailable != null && dbAvailable != null) {
            redisMinusDb = (long) redisAvailable - dbAvailable;
            differences.put("redisMinusDb", redisMinusDb);
            if (precheckEnabled) {
                // 在途请求已在 Redis 扣减但尚未落 DB，Redis 应比 DB 少 pendingQty
                long expectedRedis = (long) dbAvailable - pendingQty;
                redisMinusExpected = (long) redisAvailable - expectedRedis;
                differences.put("redisMinusExpected", redisMinusExpected);
            }
        }

        boolean stockExists = dbTotal != null && dbAvailable != null && dbSold != null;
        boolean consistent = stockExists
                && stockConserved == 0
                && soldMinusFlow == 0
                && preDecrQty == orderStats.getTotalQuantity()
                && rollbackQty == orderStats.getClosedQuantity()
                && confirmQty == orderStats.getPaidQuantity()
                && preDecrCount == orderStats.getTotalCount();
        if (precheckEnabled) {
            // precheck 开启时 Redis 必须已预热，且应等于“DB 可用 - 在途预扣”
            consistent = consistent && redisAvailable != null && redisMinusExpected != null
                    && redisMinusExpected == 0;
        }
        boolean readyForStress = consistent && pendingCount == 0;

        ReconcileReport report = new ReconcileReport();
        report.setActivityId(activityId);
        report.setRedisAvailable(redisAvailable);
        report.setDbAvailable(dbAvailable);
        report.setDbTotal(dbTotal);
        report.setDbSold(dbSold);
        report.setOrderCount(orderStats.getTotalCount());
        report.setOrderQuantity(orderStats.getTotalQuantity());
        report.setPaidQuantity(orderStats.getPaidQuantity());
        report.setClosedQuantity(orderStats.getClosedQuantity());
        report.setPreDecrCount(preDecrCount);
        report.setPreDecrQty(preDecrQty);
        report.setRollbackCount(rollbackCount);
        report.setRollbackQty(rollbackQty);
        report.setConfirmCount(confirmCount);
        report.setConfirmQty(confirmQty);
        report.setPendingRequestCount(pendingCount);
        report.setPendingRequestQuantity(pendingQty);
        report.setPrecheckEnabled(precheckEnabled);
        report.setDifferences(differences);
        report.setConsistent(consistent);
        report.setReadyForStress(readyForStress);
        if (!stockExists) {
            report.setConsistent(false);
            report.setReadyForStress(false);
            report.setNote("活动不存在或库存未初始化");
        } else {
            report.setNote(consistent
                    ? (readyForStress ? "四方口径一致，可以进行压测" : "四方口径一致，但仍有在途请求")
                    : "存在对账差异，请查看 differences");
        }
        return report;
    }
}
