import { API_BASE_URL, request } from "./backendApi";
import { authHeaders, notifyUnauthorized } from "./auth";

/** 订单提交返回真实 HTTP 状态；状态与事件从书城后端读取，供结算页和管理员运维页共用。 */
export function submitOrder(items, simulateFailure = false) {
  const body = { items, simulateFailure };
  return request("/api/orders", {
    method: "POST",
    body: JSON.stringify(body),
    withResponse: true,
  }).then((response) => ({
    ...response,
    request: { method: "POST", path: "/api/orders", body },
  }));
}

/** 用排队编号读取服务端任务快照，进入或刷新进度页时据此判断是否订阅。 */
export function fetchOrderJob(id) {
  return request(`/api/orders/${encodeURIComponent(id)}`);
}

/** 以管理员的登录凭证访问运行检查接口，options 可指定清缓存或执行分析的请求方法。 */
export function fetchArchitecture(path = "", options = {}) {
  return request(`/api/admin/architecture${path}`, options);
}

/** 读取所有基础设施实时状态、缓存计数、图书分类分布和最近异步订单任务。 */
export function fetchArchitectureOverview() {
  return fetchArchitecture("/overview");
}

/** 读取管理控制台快捷入口与连接凭证（仅管理员）。 */
export function fetchArchitectureConsoles() {
  return fetchArchitecture("/consoles");
}

/** 读取完整 Neo4j 用户-图书关系图谱。 */
export function fetchArchitectureGraph() {
  return fetchArchitecture("/graph");
}

/** 触发 MySQL 真实账号与历史订单向 Neo4j 的全量对账回填。 */
export function syncArchitectureGraph() {
  return fetchArchitecture("/graph/sync", { method: "POST" });
}

/** 清空 Redis 中全部图书详情缓存。 */
export function clearAllBookCache() {
  return fetchArchitecture("/cache", { method: "DELETE" });
}

/** 拉取后端真实 OpenAPI 3.0 接口规约 JSON。 */
export async function fetchOpenApiSpec() {
  const response = await fetch(`${API_BASE_URL}/v3/api-docs`);
  if (!response.ok) {
    throw new Error(`无法读取接口规约（HTTP ${response.status}）`);
  }
  return response.json();
}

async function assistantAdminRequest(path, options = {}) {
  const response = await fetch(`/assistant-api${path}`, {
    ...options,
    headers: {
      "Content-Type": "application/json",
      ...authHeaders(),
      ...(options.headers || {}),
    },
  });
  if (response.status === 401) {
    notifyUnauthorized();
  }
  const body = await response.json().catch(() => ({}));
  if (!response.ok) {
    throw new Error(body?.detail || body?.message || `请求失败（HTTP ${response.status}）`);
  }
  return body;
}

/** 读取 Agent 当前 LLM 配置（密钥已脱敏）。 */
export function fetchAgentLlmConfig() {
  return assistantAdminRequest("/api/assistant/admin/llm-config");
}

/** 热更新 Agent LLM API 配置并持久化至 ebook-agent/.env。 */
export function updateAgentLlmConfig(payload) {
  return assistantAdminRequest("/api/assistant/admin/llm-config", {
    method: "PUT",
    body: JSON.stringify(payload),
  });
}

/** 使用草稿配置或当前配置测试 LLM API 连通性。 */
export function testAgentLlmConfig(payload) {
  return assistantAdminRequest("/api/assistant/admin/llm-config/test", {
    method: "POST",
    body: JSON.stringify(payload),
  });
}

/** 查询文本实时向量化服务健康状态。 */
export function fetchEmbeddingHealth() {
  return assistantAdminRequest("/v1/embeddings/health");
}

/** 对指定文本执行一次实时向量化探测并返回耗时与向量结果。 */
export async function probeEmbeddingText(text) {
  const started = performance.now();
  const data = await assistantAdminRequest("/v1/embeddings", {
    method: "POST",
    body: JSON.stringify({ input: text }),
  });
  return {
    ...data,
    latencyMs: Math.round(performance.now() - started),
  };
}

/** 按 SSE 空行分帧，保留跨网络分片的 UTF-8 字符。JWT 使用请求头发送。 */
export async function watchOrder(id, onEvent, signal) {
  const response = await fetch(
    `${API_BASE_URL}/api/orders/${encodeURIComponent(id)}/stream`,
    {
      headers: { ...authHeaders(), Accept: "text/event-stream" },
      signal,
    },
  );
  if (response.status === 401) {
    notifyUnauthorized();
  }
  if (!response.ok) {
    throw new Error(`订单进度接口返回 HTTP ${response.status}`);
  }
  const reader = response.body.getReader();
  const decoder = new TextDecoder();
  let buffer = "";
  try {
    while (true) {
      const { value, done } = await reader.read();
      // 网络分片可能拆开中文字符或事件帧，解码器保留字节状态，buffer 保留尚未结束的帧。
      buffer += decoder.decode(value, { stream: !done });
      buffer = buffer.replace(/\r\n/g, "\n");
      let boundary;
      while ((boundary = buffer.indexOf("\n\n")) >= 0) {
        const frame = buffer.slice(0, boundary);
        buffer = buffer.slice(boundary + 2);
        // 同一 SSE 事件可包含多行 data，按协议拼接后再解析 JSON。
        const data = frame
          .split("\n")
          .filter((line) => line.startsWith("data:"))
          .map((line) => line.slice(5).trimStart())
          .join("\n");
        if (data) {
          const event = JSON.parse(data);
          const name =
            frame
              .split("\n")
              .find((line) => line.startsWith("event:"))
              ?.slice(6)
              .trim() || "message";
          onEvent(event, {
            event: name,
            httpStatus: response.status,
            contentType: response.headers.get("content-type"),
            path: new URL(response.url).pathname,
          });
          if (["SUCCEEDED", "FAILED"].includes(event.status)) {
            return;
          }
        }
      }
      if (done) {
        throw new Error("订单进度连接中断，请刷新读取最新状态");
      }
    }
  } finally {
    await reader.cancel().catch(() => {});
    reader.releaseLock();
  }
}

/** 压测保留每个请求的真实状态与缓存响应头，429 作为验证结果返回。 */
export async function probeDetail(id) {
  const started = performance.now();
  const response = await fetch(
    `${API_BASE_URL}/api/v1/books/${encodeURIComponent(id)}`,
    { headers: authHeaders() },
  );
  return {
    status: response.status,
    cache: response.headers.get("X-Book-Cache") || "—",
    elapsedMs: Math.round(performance.now() - started),
    body: await response.json(),
  };
}
