package com.ebook.orders;

import java.util.Map;

/** 分布式下单 Saga 编排服务契约。 */
public interface OrderSagaService {

    /** 协调库存预留与订单入库；失败时自动触发库存补偿释放。 */
    Map<String, Object> place(OrderSagaCommand command);
}
