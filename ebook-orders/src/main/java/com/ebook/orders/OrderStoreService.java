package com.ebook.orders;

import java.util.List;
import java.util.Map;

/** 订单库持久化服务契约。 */
public interface OrderStoreService {

    /** 在订单库本地事务中写入订单主表与明细，总价按成交快照计算。 */
    Map<String, Object> create(OrderSagaCommand command, List<Map<String, Object>> snapshots);

    /** 查询订单列表；传入 userId 时仅返回该用户记录。 */
    List<Map<String, Object>> list(Long userId);

    /** 按唯一 requestId 查询已提交订单。 */
    List<Map<String, Object>> byRequest(String requestId);

    /** 更新订单状态（pending / paid / cancelled）。 */
    Map<String, Object> update(String orderNo, Long userId, String status);
}
