package com.ebook.backend.architecture;

import com.ebook.backend.recommend.SocialGraphService;
import com.ebook.backend.security.CurrentUser;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** 管理员系统运维 REST 控制器，统一委托 {@link OpsMonitorService} 与 {@link SocialGraphService}。 */
@RestController
@RequestMapping("/api/admin/architecture")
@Profile("!test")
public class ArchitectureController {
    private final CurrentUser identity;
    private final OpsMonitorService monitorService;
    private final ObjectProvider<SocialGraphService> socialGraphProvider;

    public ArchitectureController(
            CurrentUser identity,
            OpsMonitorService monitorService,
            ObjectProvider<SocialGraphService> socialGraphProvider) {
        this.identity = identity;
        this.monitorService = monitorService;
        this.socialGraphProvider = socialGraphProvider;
    }

    /** 校验管理员身份，返回缓存计数、详情限流配置和业务库名称。 */
    @GetMapping
    public Map<String, Object> state() {
        identity.adminId(null);
        return monitorService.state();
    }

    /** 实时探测各基础设施健康状态、响应延迟与关键业务指标。 */
    @GetMapping("/overview")
    public Map<String, Object> overview() {
        identity.adminId(null);
        return monitorService.overview();
    }

    /** 返回管理控制台快捷入口与连接凭证（仅管理员可访问）。 */
    @GetMapping("/consoles")
    public List<Map<String, Object>> consoles() {
        identity.adminId(null);
        return monitorService.consoles();
    }

    /** 返回完整的 Neo4j 用户-图书社交图谱。 */
    @GetMapping("/graph")
    public Map<String, Object> graph() {
        identity.adminId(null);
        return requireSocialGraph().getFullGraph();
    }

    /** 手动触发 MySQL 真实账号与历史订单向 Neo4j 的全量对账回填。 */
    @PostMapping("/graph/sync")
    public Map<String, Object> syncGraph() {
        identity.adminId(null);
        return requireSocialGraph().backfillFromBusinessData();
    }

    /** 清空全部图书详情 Redis 缓存。 */
    @DeleteMapping("/cache")
    public Map<String, Object> invalidateAll() {
        identity.adminId(null);
        return monitorService.invalidateAllCache();
    }

    /** 删除指定图书的 Redis 详情键。 */
    @DeleteMapping("/cache/{id}")
    public ResponseEntity<Void> invalidate(@PathVariable Long id) {
        identity.adminId(null);
        monitorService.invalidateCache(id);
        return ResponseEntity.noContent().build();
    }

    /** 以排队编号关联任务行、库存预留及订单库记录。 */
    @GetMapping("/orders/{id}")
    public Map<String, Object> order(@PathVariable String id) {
        identity.adminId(null);
        return monitorService.traceOrder(id);
    }

    /** 顺序执行测试库建表与造数脚本，返回真实行数与 EXPLAIN 执行计划。 */
    @PostMapping("/benchmark")
    public Map<String, Object> benchmark() throws Exception {
        identity.adminId(null);
        return monitorService.runBenchmark();
    }

    private SocialGraphService requireSocialGraph() {
        SocialGraphService service = socialGraphProvider.getIfAvailable();
        if (service == null) {
            throw new IllegalStateException("图谱服务暂未启用");
        }
        return service;
    }
}
