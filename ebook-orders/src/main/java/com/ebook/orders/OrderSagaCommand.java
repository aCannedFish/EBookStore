package com.ebook.orders;

import java.util.List;

/** 订单中心接收的 Saga 下单命令，包含书城校验后的用户身份、请求编号、明细和故障开关。 */
public record OrderSagaCommand(
        String requestId,
        Long userId,
        String username,
        List<Line> items,
        boolean simulateFailure,
        boolean fromCart) {

    /** 库存 RPC 的商品行，传递书目主键与购买数量。 */
    public record Line(Long bookId, int qty) {}
}
