package com.ebook.backend.architecture;

import java.util.List;
import java.util.Map;

/** 管理员系统运维与多库健康探测服务契约。 */
public interface OpsMonitorService {

    /** 返回缓存计数、限流配置、队列主题与数据库名。 */
    Map<String, Object> state();

    /** 实时探测全部基础设施与微服务健康状态、延迟、缓存与队列概览。 */
    Map<String, Object> overview();

    /** 返回 Swagger UI、Neo4j Browser、Milvus Attu 控制台快捷入口与连接凭证。 */
    List<Map<String, Object>> consoles();

    /** 清空全部图书详情 Redis 缓存。 */
    Map<String, Object> invalidateAllCache();

    /** 删除指定图书的 Redis 详情缓存键。 */
    void invalidateCache(Long bookId);

    /** 关联查询排队任务、库存预留与订单库记录。 */
    Map<String, Object> traceOrder(String requestId);

    /** 初始化/分析 10 万条测试书目并返回 EXPLAIN 执行计划。 */
    Map<String, Object> runBenchmark() throws Exception;
}
