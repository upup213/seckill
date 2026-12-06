package com.seckilllab.bootstrap.controller;

import com.seckilllab.common.result.Result;
import com.seckilllab.common.web.UserContext;
import com.seckilllab.order.api.OrderService;
import com.seckilllab.order.api.dto.OrderView;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 订单查询入口。
 */
@RestController
@RequestMapping("/api/orders")
public class OrderController {

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    @GetMapping("/{orderNo}")
    public Result<OrderView> getOrder(@PathVariable String orderNo) {
        return Result.ok(orderService.getOrder(UserContext.requireUserId(), orderNo));
    }
}
