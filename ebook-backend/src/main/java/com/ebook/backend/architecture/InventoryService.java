package com.ebook.backend.architecture;

import java.util.List;
import java.util.Map;

/** 库存预留、释放与确认服务契约（Saga 库存参与方）。 */
public interface InventoryService {

    /** 库存参与方 RPC 请求体。requestId 用于去重，items 列出图书及数量。 */
    record Request(String requestId, List<OrderCommand.Line> items) {}

    /** 在本地事务中锁定预留记录与图书、逐项扣减库存并返回成交快照。 */
    List<Map<String, Object>> reserve(Request request);

    /** 按请求编号幂等补回已预留数量。 */
    void release(String requestId);

    /** 将 RESERVED 状态更新为 CONFIRMED。 */
    void confirm(String requestId);

    /** 查询预留状态以及扣减前后库存快照。 */
    Map<String, Object> describe(String requestId);
}
