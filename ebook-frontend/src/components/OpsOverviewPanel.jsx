import {
  ApiOutlined,
  CopyOutlined,
  DeleteOutlined,
  ExportOutlined,
  ReloadOutlined,
  SaveOutlined,
  ThunderboltOutlined,
} from "@ant-design/icons";
import {
  Alert,
  Button,
  Card,
  Input,
  InputNumber,
  message,
  Space,
  Spin,
  Table,
  Tag,
  Typography,
} from "antd";
import { useEffect, useState } from "react";
import { getToken } from "../api/auth";
import {
  clearAllBookCache,
  fetchAgentLlmConfig,
  fetchArchitectureOverview,
  fetchEmbeddingHealth,
  probeEmbeddingText,
  testAgentLlmConfig,
  updateAgentLlmConfig,
} from "../api/orderApi";

const LLM_PRESETS = [
  { label: "OpenAI", baseUrl: "https://api.openai.com/v1", model: "gpt-4o-mini" },
  { label: "DeepSeek", baseUrl: "https://api.deepseek.com/v1", model: "deepseek-chat" },
  { label: "通义千问", baseUrl: "https://dashscope.aliyuncs.com/compatible-mode/v1", model: "qwen-plus" },
  { label: "交大模型", baseUrl: "https://models.sjtu.edu.cn/api/v1", model: "deepseek-chat" },
];

const JOB_STATUS_COLOR = {
  SUCCEEDED: "green",
  FAILED: "red",
  PROCESSING: "blue",
  QUEUED: "default"
};

/** 运维服务总览：实时探测 7 个基础设施组件、缓存命中率、分类分布与异步订单任务。 */
export default function OpsOverviewPanel() {
  const [messageApi, messageContextHolder] = message.useMessage();
  const [data, setData] = useState(null);
  const [loading, setLoading] = useState(true);
  const [clearing, setClearing] = useState(false);
  const [error, setError] = useState("");

  // Agent LLM API 配置状态
  const [llmConfig, setLlmConfig] = useState(null);
  const [llmError, setLlmError] = useState("");
  const [llmForm, setLlmForm] = useState({
    baseUrl: "",
    model: "",
    apiKey: "",
    timeoutSeconds: 30,
    temperature: 0.2,
  });
  const [llmSaving, setLlmSaving] = useState(false);
  const [llmTesting, setLlmTesting] = useState(false);
  const [llmTestResult, setLlmTestResult] = useState(null);

  // 文本实时向量化状态与探测
  const [embedHealth, setEmbedHealth] = useState(null);
  const [embedError, setEmbedError] = useState("");
  const [probeText, setProbeText] = useState("分布式系统与高可用架构设计");
  const [probing, setProbing] = useState(false);
  const [probeResult, setProbeResult] = useState(null);

  async function loadAgentStatus() {
    const [cfgRes, embRes] = await Promise.allSettled([
      fetchAgentLlmConfig(),
      fetchEmbeddingHealth(),
    ]);
    if (cfgRes.status === "fulfilled") {
      const cfg = cfgRes.value;
      setLlmConfig(cfg);
      setLlmError("");
      setLlmForm((prev) => ({
        baseUrl: cfg.baseUrl || "",
        model: cfg.model || "",
        apiKey: prev.apiKey ? "" : "",
        timeoutSeconds: cfg.timeoutSeconds ?? 30,
        temperature: cfg.temperature ?? 0.2,
      }));
    } else {
      setLlmError(cfgRes.reason?.message || "无法连接 Agent 配置接口");
    }
    if (embRes.status === "fulfilled") {
      setEmbedHealth(embRes.value);
      setEmbedError("");
    } else {
      setEmbedError(embRes.reason?.message || "无法连接向量化服务");
    }
  }

  async function load() {
    setLoading(true);
    setError("");
    try {
      const [overview] = await Promise.all([
        fetchArchitectureOverview(),
        loadAgentStatus(),
      ]);
      setData(overview);
    } catch (failure) {
      setError(failure?.message || "无法读取服务总览");
    } finally {
      setLoading(false);
    }
  }

  async function handleSaveLlm(clearApiKey = false) {
    setLlmSaving(true);
    setLlmTestResult(null);
    setLlmError("");
    try {
      const payload = {
        baseUrl: llmForm.baseUrl.trim(),
        model: llmForm.model.trim(),
        apiKey: clearApiKey ? undefined : llmForm.apiKey.trim() || undefined,
        clearApiKey,
        timeoutSeconds: Number(llmForm.timeoutSeconds) || 30,
        temperature: llmForm.temperature ?? 0.2,
      };
      const updated = await updateAgentLlmConfig(payload);
      setLlmConfig(updated);
      setLlmForm((prev) => ({
        ...prev,
        baseUrl: updated.baseUrl,
        model: updated.model,
        apiKey: "",
        timeoutSeconds: updated.timeoutSeconds,
        temperature: updated.temperature,
      }));
      messageApi.success(
        clearApiKey ? "已清除 API Key，Agent 已切换至离线规则模式" : "Agent LLM 配置已保存并实时生效"
      );
      setData(await fetchArchitectureOverview());
    } catch (failure) {
      setLlmError(failure?.message || "保存配置失败");
    } finally {
      setLlmSaving(false);
    }
  }

  async function handleTestLlm() {
    setLlmTesting(true);
    setLlmTestResult(null);
    setLlmError("");
    try {
      const result = await testAgentLlmConfig({
        baseUrl: llmForm.baseUrl.trim(),
        model: llmForm.model.trim(),
        apiKey: llmForm.apiKey.trim() || undefined,
        timeoutSeconds: Number(llmForm.timeoutSeconds) || 30,
        temperature: llmForm.temperature ?? 0.2,
      });
      setLlmTestResult(result);
    } catch (failure) {
      setLlmTestResult({ ok: false, error: failure?.message || "连通性测试失败" });
    } finally {
      setLlmTesting(false);
    }
  }

  async function handleProbeEmbedding() {
    const text = probeText.trim();
    if (!text) {
      messageApi.warning("请输入要向量化的探测文本");
      return;
    }
    setProbing(true);
    setEmbedError("");
    try {
      const res = await probeEmbeddingText(text);
      const vector = res?.data?.[0]?.embedding || [];
      const norm = Math.sqrt(vector.reduce((sum, v) => sum + v * v, 0));
      setProbeResult({
        latencyMs: res.latencyMs,
        model: res.model,
        dimensions: res.dimensions || vector.length,
        norm: norm.toFixed(4),
        preview: vector.slice(0, 6).map((v) => Number(v).toFixed(4)).join(", "),
      });
      const latest = await fetchEmbeddingHealth();
      setEmbedHealth(latest);
      setData(await fetchArchitectureOverview());
    } catch (failure) {
      setEmbedError(failure?.message || "向量化探测失败");
    } finally {
      setProbing(false);
    }
  }

  useEffect(() => {
    load();
  }, []);

  async function handleClearCache() {
    setClearing(true);
    try {
      const result = await clearAllBookCache();
      messageApi.success(`已清空 ${result.cleared ?? 0} 个图书缓存键`);
      await load();
    } catch (failure) {
      messageApi.error(failure?.message || "清空缓存失败");
    } finally {
      setClearing(false);
    }
  }

  async function copyPassword(consoleItem, openAfter) {
    if (consoleItem.password) {
      try {
        await navigator.clipboard.writeText(consoleItem.password);
        messageApi.success(
          openAfter
            ? `已复制 ${consoleItem.name} 密码，打开后直接粘贴即可登录`
            : `已复制 ${consoleItem.name} 密码`
        );
      } catch {
        messageApi.warning(`自动复制失败，密码为：${consoleItem.password}`);
      }
    }
    if (openAfter) {
      window.open(consoleItem.url, "_blank", "noopener,noreferrer");
    }
  }

  function openConsole(consoleItem) {
    if (consoleItem.autoAuth === "token") {
      const token = getToken() || "";
      const target = token
        ? `${consoleItem.url}#token=${encodeURIComponent(token)}`
        : consoleItem.url;
      window.open(target, "_blank", "noopener,noreferrer");
      return;
    }
    if (consoleItem.autoAuth === "clipboard") {
      copyPassword(consoleItem, true);
      return;
    }
    window.open(consoleItem.url, "_blank", "noopener,noreferrer");
  }

  if (loading && !data) {
    return (
      <div className="ops-loading">
        <Spin size="small" />
        <Typography.Text type="secondary">正在探测各服务状态…</Typography.Text>
      </div>
    );
  }

  const services = data?.services || [];
  const consoles = data?.consoles || [];
  const upCount = services.filter((item) => item.status === "UP").length;
  const cache = data?.cache || {};
  const totalReads = (cache.hits || 0) + (cache.nullHits || 0) + (cache.databaseLoads || 0);
  const hitRate = totalReads > 0 ? Math.round(((cache.hits || 0) + (cache.nullHits || 0)) * 100 / totalReads) : 0;

  const categories = data?.bookCategories || [];
  const maxCategoryCount = Math.max(1, ...categories.map((item) => Number(item.bookCount || 0)));

  const jobStats = data?.orderJobStats || [];
  const totalJobs = jobStats.reduce((sum, item) => sum + Number(item.count || 0), 0);

  return (
    <div className="ops-stack">
      {messageContextHolder}
      {error ? <Alert type="warning" showIcon message={error} /> : null}

      {consoles.length > 0 ? (
        <div className="ops-console-grid" aria-label="控制台快捷入口">
          {consoles.map((item) => (
            <div className="ops-console-card" key={item.key}>
              <div className="ops-console-card__head">
                <span className="ops-console-card__name">{item.name}</span>
                <span className="ops-console-card__sub">{item.subtitle}</span>
              </div>
              <div className="ops-console-card__hint">{item.hint}</div>
              <div className="ops-console-card__actions">
                <Space size={8} wrap>
                  <Button
                    size="small"
                    type="primary"
                    icon={<ExportOutlined />}
                    onClick={() => openConsole(item)}
                  >
                    {item.autoAuth === "token"
                      ? "打开并自动鉴权"
                      : item.autoAuth === "clipboard"
                        ? "打开并复制密码"
                        : "打开控制台"}
                  </Button>
                  {item.autoAuth === "clipboard" ? (
                    <Button
                      size="small"
                      icon={<CopyOutlined />}
                      onClick={() => copyPassword(item, false)}
                    >
                      复制密码
                    </Button>
                  ) : null}
                </Space>
              </div>
            </div>
          ))}
        </div>
      ) : null}

      <div className="ops-toolbar">
        <div className="ops-meta-bar ops-meta-bar--flush">
          <span>健康服务：{upCount} / {services.length}</span>
          <span>限流阈值：{data?.limiter?.qps ?? "-"} QPS</span>
          <span>Redis 缓存键：{cache.cachedKeys ?? 0}</span>
        </div>
        <div className="ops-toolbar__actions">
          <Button
            size="small"
            icon={<DeleteOutlined />}
            loading={clearing}
            onClick={handleClearCache}
          >
            清空图书缓存
          </Button>
          <Button
            size="small"
            icon={<ReloadOutlined />}
            loading={loading}
            onClick={load}
          >
            刷新状态
          </Button>
        </div>
      </div>

      <div className="ops-service-grid">
        {services.map((svc) => {
          const isUp = svc.status === "UP";
          const metrics = Object.entries(svc.metrics || {});
          return (
            <div className={`ops-service-card${isUp ? "" : " ops-service-card--down"}`} key={svc.key}>
              <div className="ops-service-card__head">
                <span className="ops-service-card__name">
                  <span className={`ops-dot${isUp ? " ops-dot--up" : " ops-dot--down"}`} />
                  {svc.name}
                </span>
                <span className="ops-service-card__latency">{svc.latencyMs} ms</span>
              </div>
              <div className="ops-service-card__detail" title={svc.detail}>{svc.detail}</div>
              {metrics.length > 0 ? (
                <div className="ops-service-card__metrics">
                  {metrics.map(([label, value]) => (
                    <span key={label}>
                      {label} <strong>{value}</strong>
                    </span>
                  ))}
                </div>
              ) : null}
            </div>
          );
        })}
      </div>

      <div className="ops-two-col">
        <Card
          size="small"
          title="Agent 模型配置（LLM API）"
          extra={
            llmConfig ? (
              <Tag color={llmConfig.configured ? "green" : "default"}>
                {llmConfig.configured ? "远程模型已启用" : "离线规则模式"}
              </Tag>
            ) : null
          }
        >
          {llmError ? (
            <Alert type="warning" showIcon message={llmError} style={{ marginBottom: 10 }} />
          ) : null}
          <div className="ops-llm-presets">
            <span className="ops-inline-meta">快速预设：</span>
            <Space size={6} wrap>
              {LLM_PRESETS.map((preset) => (
                <Button
                  key={preset.label}
                  size="small"
                  onClick={() =>
                    setLlmForm((prev) => ({
                      ...prev,
                      baseUrl: preset.baseUrl,
                      model: preset.model,
                    }))
                  }
                >
                  {preset.label}
                </Button>
              ))}
            </Space>
          </div>
          <div className="ops-llm-form">
            <div className="ops-llm-row">
              <label className="ops-llm-label">Base URL</label>
              <Input
                size="small"
                placeholder="https://api.openai.com/v1"
                value={llmForm.baseUrl}
                onChange={(e) => setLlmForm((prev) => ({ ...prev, baseUrl: e.target.value }))}
              />
            </div>
            <div className="ops-llm-row">
              <label className="ops-llm-label">模型名称</label>
              <Input
                size="small"
                placeholder="gpt-4o-mini / deepseek-chat"
                value={llmForm.model}
                onChange={(e) => setLlmForm((prev) => ({ ...prev, model: e.target.value }))}
              />
            </div>
            <div className="ops-llm-row">
              <label className="ops-llm-label">API Key</label>
              <Input.Password
                size="small"
                placeholder={
                  llmConfig?.hasApiKey
                    ? `已保存（${llmConfig.apiKeyMasked}），留空保持不变`
                    : "输入新的 API Key"
                }
                value={llmForm.apiKey}
                onChange={(e) => setLlmForm((prev) => ({ ...prev, apiKey: e.target.value }))}
              />
            </div>
            <div className="ops-llm-row">
              <label className="ops-llm-label">超时 / 温度</label>
              <Space size={8} wrap>
                <InputNumber
                  size="small"
                  min={1}
                  max={300}
                  style={{ width: 108 }}
                  suffix="s"
                  value={llmForm.timeoutSeconds}
                  onChange={(value) =>
                    setLlmForm((prev) => ({ ...prev, timeoutSeconds: value ?? 30 }))
                  }
                />
                <InputNumber
                  size="small"
                  min={0}
                  max={2}
                  step={0.1}
                  style={{ width: 92 }}
                  value={llmForm.temperature}
                  onChange={(value) =>
                    setLlmForm((prev) => ({ ...prev, temperature: value ?? 0.2 }))
                  }
                />
              </Space>
            </div>
          </div>
          <Space size={8} wrap style={{ marginTop: 12 }}>
            <Button
              size="small"
              type="primary"
              icon={<SaveOutlined />}
              loading={llmSaving}
              disabled={!llmForm.baseUrl.trim() || !llmForm.model.trim()}
              onClick={() => handleSaveLlm(false)}
            >
              保存并生效
            </Button>
            <Button
              size="small"
              icon={<ApiOutlined />}
              loading={llmTesting}
              onClick={handleTestLlm}
            >
              测试连通性
            </Button>
            {llmConfig?.hasApiKey ? (
              <Button
                size="small"
                danger
                disabled={llmSaving}
                onClick={() => handleSaveLlm(true)}
              >
                清除密钥
              </Button>
            ) : null}
          </Space>
          {llmTestResult ? (
            <Alert
              style={{ marginTop: 10 }}
              type={llmTestResult.ok ? "success" : "error"}
              showIcon
              message={
                llmTestResult.ok
                  ? `连通成功（${llmTestResult.latencyMs} ms · ${llmTestResult.model}）`
                  : `连通失败：${llmTestResult.error}`
              }
              description={
                llmTestResult.ok && llmTestResult.replyPreview
                  ? `模型返回：${llmTestResult.replyPreview}`
                  : undefined
              }
            />
          ) : null}
        </Card>

        <Card
          size="small"
          title="文本实时向量化服务（Embedding）"
          extra={
            embedHealth ? (
              <Tag color={embedHealth.status === "ok" ? "green" : "red"}>
                {embedHealth.loaded ? "模型已常驻内存" : "按需加载就绪"}
              </Tag>
            ) : null
          }
        >
          {embedError ? (
            <Alert type="warning" showIcon message={embedError} style={{ marginBottom: 10 }} />
          ) : null}
          <div className="ops-embed-meta">
            <div>
              <span>服务状态</span>
              <strong>
                <span
                  className={`ops-dot${embedHealth?.status === "ok" ? " ops-dot--up" : " ops-dot--down"}`}
                  style={{ marginRight: 6 }}
                />
                {embedHealth?.status === "ok" ? "运行中" : "不可用"}
              </strong>
            </div>
            <div>
              <span>模型名称</span>
              <strong>{embedHealth?.model || "-"}</strong>
            </div>
            <div>
              <span>运行模式 / 维度</span>
              <strong>{embedHealth ? `${embedHealth.mode} · ${embedHealth.dimensions} 维` : "-"}</strong>
            </div>
            <div>
              <span>接口地址</span>
              <Typography.Text code>{embedHealth?.endpoint || "/v1/embeddings"}</Typography.Text>
            </div>
          </div>

          <div className="ops-embed-probe">
            <div className="ops-inspector-label">在线向量化探测</div>
            <div className="ops-embed-probe__row">
              <Input
                size="small"
                placeholder="输入待向量化的文本"
                value={probeText}
                onChange={(e) => setProbeText(e.target.value)}
                onPressEnter={handleProbeEmbedding}
              />
              <Button
                size="small"
                type="primary"
                icon={<ThunderboltOutlined />}
                loading={probing}
                onClick={handleProbeEmbedding}
              >
                执行探测
              </Button>
            </div>
            {probeResult ? (
              <div className="ops-embed-probe__result">
                <div className="ops-kpi-sub" style={{ marginTop: 0 }}>
                  <span>耗时 <strong>{probeResult.latencyMs} ms</strong></span>
                  <span>维度 <strong>{probeResult.dimensions}</strong></span>
                  <span>L2 范数 <strong>{probeResult.norm}</strong></span>
                </div>
                <pre className="api-design-pre">[{probeResult.preview}, …]</pre>
              </div>
            ) : null}
          </div>
        </Card>
      </div>

      <div className="ops-two-col">
        <Card size="small" title="图书分类分布">
          {categories.length === 0 ? (
            <Typography.Text type="secondary">暂无分类数据</Typography.Text>
          ) : (
            <div className="ops-bars">
              {categories.map((row) => {
                const count = Number(row.bookCount || 0);
                const pct = Math.max(4, Math.round((count / maxCategoryCount) * 100));
                return (
                  <div className="ops-bar-row" key={row.category}>
                    <span className="ops-bar-row__label">{row.category || "未分类"}</span>
                    <div className="ops-bar-row__track">
                      <div className="ops-bar-row__fill" style={{ width: `${pct}%` }} />
                    </div>
                    <span className="ops-bar-row__value">{count} 本 · 库存 {row.totalStock}</span>
                  </div>
                );
              })}
            </div>
          )}
        </Card>

        <Card size="small" title="缓存与异步队列">
          <div className="ops-kpi-block">
            <div className="ops-kpi-row">
              <span>详情缓存命中率</span>
              <strong>{hitRate}%</strong>
            </div>
            <div className="ops-bar-row__track">
              <div className="ops-bar-row__fill ops-bar-row__fill--ok" style={{ width: `${hitRate}%` }} />
            </div>
            <div className="ops-kpi-sub">
              <span>命中 {cache.hits ?? 0}</span>
              <span>空值命中 {cache.nullHits ?? 0}</span>
              <span>回源查库 {cache.databaseLoads ?? 0}</span>
            </div>
          </div>

          <div className="ops-kpi-block ops-kpi-block--spaced">
            <div className="ops-kpi-row">
              <span>异步订单任务（order_jobs）</span>
              <strong>共 {totalJobs} 条</strong>
            </div>
            <div className="ops-job-pills">
              {jobStats.length === 0 ? (
                <Typography.Text type="secondary">暂无任务记录</Typography.Text>
              ) : (
                jobStats.map((item) => (
                  <Tag key={item.status} color={JOB_STATUS_COLOR[item.status] || "default"}>
                    {item.status}: {item.count}
                  </Tag>
                ))
              )}
            </div>
          </div>
        </Card>
      </div>

      <Card size="small" title="最近异步订单任务">
        <Table
          size="small"
          pagination={false}
          rowKey="id"
          scroll={{ x: 640 }}
          dataSource={data?.recentOrderJobs || []}
          locale={{ emptyText: "暂无异步订单任务" }}
          columns={[
            {
              title: "请求编号",
              dataIndex: "id",
              ellipsis: true,
              render: (value) => <Typography.Text code>{value}</Typography.Text>
            },
            { title: "用户ID", dataIndex: "userId", width: 84 },
            {
              title: "状态",
              dataIndex: "status",
              width: 112,
              render: (value) => <Tag color={JOB_STATUS_COLOR[value] || "default"}>{value}</Tag>
            },
            { title: "消息", dataIndex: "message", ellipsis: true },
            {
              title: "更新时间",
              dataIndex: "updatedAt",
              width: 190,
              render: (value) => value ? String(value).replace("T", " ").slice(0, 19) : "-"
            }
          ]}
        />
      </Card>
    </div>
  );
}
