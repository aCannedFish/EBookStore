import {
  ClearOutlined,
  CopyOutlined,
  ExportOutlined,
  LockOutlined,
  PlayCircleOutlined,
  ReloadOutlined,
  SearchOutlined,
  UnlockOutlined,
} from "@ant-design/icons";
import {
  Alert,
  Button,
  Checkbox,
  Collapse,
  Empty,
  Input,
  message,
  Modal,
  Select,
  Space,
  Spin,
  Table,
  Tag,
  Typography,
} from "antd";
import { useEffect, useMemo, useState } from "react";
import { getToken } from "../api/auth";
import { API_BASE_URL } from "../api/backendApi";
import { fetchOpenApiSpec } from "../api/orderApi";
import { getSnapshot } from "../data/appStore";

const METHOD_COLOR = {
  GET: "blue",
  POST: "green",
  PUT: "gold",
  PATCH: "purple",
  DELETE: "red",
};

const PUBLIC_PATHS = new Set([
  "/api/v1/users/login",
  "/api/v1/users/register",
  "/api/v1/runtime",
]);

function normalizeBearerToken(raw) {
  return String(raw || "")
    .trim()
    .replace(/^Bearer\s+/i, "")
    .trim();
}

/** UTF-8 安全解码 JWT Payload，兼容包含中文用户名（如“用户A”）的 Token。 */
function decodeJwtPayload(token) {
  try {
    const clean = normalizeBearerToken(token);
    const parts = clean.split(".");
    if (parts.length < 2) return null;
    const base64 = parts[1].replace(/-/g, "+").replace(/_/g, "/");
    const padded = base64 + "=".repeat((4 - (base64.length % 4)) % 4);
    const binary = window.atob(padded);
    const bytes = Uint8Array.from(binary, (ch) => ch.charCodeAt(0));
    const json = new TextDecoder("utf-8").decode(bytes);
    return JSON.parse(json);
  } catch {
    return null;
  }
}

function resolveSchema(schema, schemas, depth = 0) {
  if (!schema || depth > 5) return null;
  if (schema.$ref && typeof schema.$ref === "string") {
    const refName = schema.$ref.split("/").pop();
    return resolveSchema(schemas?.[refName], schemas, depth + 1);
  }
  return schema;
}

function buildSampleValue(schema, schemas, depth = 0) {
  if (depth > 4) return {};
  const resolved = resolveSchema(schema, schemas, depth);
  if (!resolved) return "";
  if (resolved.example !== undefined) return resolved.example;
  if (resolved.default !== undefined) return resolved.default;
  if (Array.isArray(resolved.enum) && resolved.enum.length > 0) {
    return resolved.enum[0];
  }
  if (resolved.type === "object" || resolved.properties) {
    const obj = {};
    Object.entries(resolved.properties || {}).forEach(([key, prop]) => {
      obj[key] = buildSampleValue(prop, schemas, depth + 1);
    });
    return obj;
  }
  if (resolved.type === "array") {
    return [buildSampleValue(resolved.items, schemas, depth + 1)];
  }
  if (resolved.type === "integer") return 0;
  if (resolved.type === "number") return 0;
  if (resolved.type === "boolean") return false;
  if (resolved.format === "date-time") return new Date().toISOString();
  if (resolved.format === "date") return new Date().toISOString().slice(0, 10);
  if (resolved.format === "email") return "user@example.com";
  return "";
}

function extractBodyTemplate(requestBody, schemas) {
  const content = requestBody?.content;
  if (!content) return "";
  const media =
    content["application/json"] ||
    content["*/*"] ||
    Object.values(content)[0];
  if (!media?.schema) return "";
  if (media.example !== undefined) {
    return JSON.stringify(media.example, null, 2);
  }
  return JSON.stringify(buildSampleValue(media.schema, schemas), null, 2);
}

function buildCurlCommand({ method, url, headers, body }) {
  const parts = [`curl -X ${method}`];
  Object.entries(headers || {}).forEach(([key, value]) => {
    parts.push(`-H "${key}: ${String(value).replace(/"/g, '\\"')}"`);
  });
  if (body) {
    parts.push(`-d '${body.replace(/'/g, "'\\''")}'`);
  }
  parts.push(`"${url}"`);
  return parts.join(" ");
}

function statusTagColor(status) {
  if (status >= 200 && status < 300) return "green";
  if (status >= 300 && status < 400) return "blue";
  if (status >= 400 && status < 500) return "orange";
  return "red";
}

function formatBytes(bytes) {
  if (bytes < 1024) return `${bytes} B`;
  return `${(bytes / 1024).toFixed(1)} KB`;
}

/** 单个接口的在线调试工作台（类似 Swagger UI Try it out）。 */
function EndpointWorkbench({ ep, schemas, authToken, onApplyToken, messageApi }) {
  const defaultTemplate = useMemo(
    () => extractBodyTemplate(ep.requestBody, schemas),
    [ep.requestBody, schemas],
  );
  const [paramValues, setParamValues] = useState(() => {
    const init = {};
    ep.parameters.forEach((p) => {
      const def = p.schema?.default ?? p.example ?? "";
      init[`${p.in}:${p.name}`] = def === "" ? "" : String(def);
    });
    return init;
  });
  const [bodyText, setBodyText] = useState(defaultTemplate);
  const [useAuth, setUseAuth] = useState(!PUBLIC_PATHS.has(ep.path));
  const [sending, setSending] = useState(false);
  const [resp, setResp] = useState(null);
  const [execError, setExecError] = useState("");
  const [showAllHeaders, setShowAllHeaders] = useState(false);

  const hasBody = Boolean(ep.requestBody) && !["GET", "HEAD"].includes(ep.method);

  function buildTargetRequest() {
    let resolvedPath = ep.path;
    const query = new URLSearchParams();
    const headers = {};
    const missing = [];

    ep.parameters.forEach((param) => {
      const key = `${param.in}:${param.name}`;
      const raw = String(paramValues[key] ?? "").trim();
      if (param.in === "path") {
        if (!raw) {
          missing.push(param.name);
        } else {
          resolvedPath = resolvedPath.replace(
            `{${param.name}}`,
            encodeURIComponent(raw),
          );
        }
      } else if (param.in === "query") {
        if (raw !== "") {
          query.set(param.name, raw);
        } else if (param.required) {
          missing.push(param.name);
        }
      } else if (param.in === "header") {
        if (raw !== "") {
          headers[param.name] = raw;
        } else if (param.required) {
          missing.push(param.name);
        }
      }
    });

    const cleanToken = normalizeBearerToken(authToken);
    if (useAuth && cleanToken) {
      headers.Authorization = `Bearer ${cleanToken}`;
    }
    if (hasBody) {
      headers["Content-Type"] = "application/json";
    }

    const qs = query.toString();
    const relativeUrl = `${resolvedPath}${qs ? `?${qs}` : ""}`;
    const fullUrl = `${API_BASE_URL}${relativeUrl}`;
    return { missing, relativeUrl, fullUrl, headers };
  }

  async function execute() {
    setExecError("");
    const { missing, relativeUrl, fullUrl, headers } = buildTargetRequest();
    if (missing.length > 0) {
      setExecError(`请先填写必填参数：${missing.join("、")}`);
      return;
    }

    let payload = undefined;
    if (hasBody && bodyText.trim()) {
      try {
        JSON.parse(bodyText);
        payload = bodyText;
      } catch (err) {
        setExecError(`请求体不是合法 JSON：${err.message}`);
        return;
      }
    }

    setSending(true);
    const start = performance.now();
    try {
      // 直接使用原生 fetch，避免 401/403 调试结果触发全局登出跳转。
      const response = await fetch(fullUrl, {
        method: ep.method,
        headers,
        body: payload,
      });
      const elapsedMs = Math.round(performance.now() - start);
      const rawText = await response.text();
      const responseHeaders = [];
      response.headers.forEach((value, key) => {
        responseHeaders.push([key, value]);
      });

      let parsedJson = null;
      let prettyBody = rawText;
      if (rawText) {
        try {
          parsedJson = JSON.parse(rawText);
          prettyBody = JSON.stringify(parsedJson, null, 2);
        } catch {
          prettyBody = rawText;
        }
      }

      setResp({
        url: relativeUrl,
        status: response.status,
        statusText: response.statusText || "",
        elapsedMs,
        sizeBytes: new TextEncoder().encode(rawText).length,
        headers: responseHeaders,
        body: prettyBody,
        accessToken:
          parsedJson && typeof parsedJson.accessToken === "string"
            ? parsedJson.accessToken
            : "",
        accessUser:
          parsedJson?.user && typeof parsedJson.user.username === "string"
            ? parsedJson.user.username
            : "",
      });
    } catch (err) {
      setExecError(err?.message || "请求发送失败，请确认后端服务已启动");
    } finally {
      setSending(false);
    }
  }

  function handleFormatBody() {
    try {
      setBodyText(JSON.stringify(JSON.parse(bodyText), null, 2));
      setExecError("");
    } catch (err) {
      setExecError(`无法格式化 JSON：${err.message}`);
    }
  }

  async function handleCopyCurl() {
    const { fullUrl, headers } = buildTargetRequest();
    const absoluteUrl = fullUrl.startsWith("http")
      ? fullUrl
      : `${window.location.origin}${fullUrl}`;
    const cmd = buildCurlCommand({
      method: ep.method,
      url: absoluteUrl,
      headers,
      body: hasBody ? bodyText.trim() : "",
    });
    try {
      await navigator.clipboard.writeText(cmd);
      messageApi.success("已复制 cURL 命令");
    } catch {
      messageApi.error("复制失败");
    }
  }

  const keyHeaders = useMemo(() => {
    if (!resp) return [];
    if (showAllHeaders) return resp.headers;
    const important = new Set([
      "content-type",
      "x-book-cache",
      "www-authenticate",
      "location",
    ]);
    const filtered = resp.headers.filter(([k]) => important.has(k.toLowerCase()));
    return filtered.length > 0 ? filtered : resp.headers.slice(0, 6);
  }, [resp, showAllHeaders]);

  return (
    <div className="ops-tester">
      {ep.description ? (
        <Typography.Paragraph style={{ marginBottom: 8 }}>
          {ep.description}
        </Typography.Paragraph>
      ) : null}

      {ep.parameters.length > 0 ? (
        <div className="ops-tester__section">
          <div className="ops-inspector-label">请求参数（Parameters）</div>
          <div className="ops-param-grid">
            {ep.parameters.map((param) => {
              const key = `${param.in}:${param.name}`;
              const resolved = resolveSchema(param.schema, schemas);
              const typeLabel = resolved?.type || "string";
              return (
                <div className="ops-param-row" key={key}>
                  <div className="ops-param-meta">
                    <span className="ops-param-name">
                      {param.name}
                      {param.required ? <span className="ops-required">*</span> : null}
                    </span>
                    <span className="ops-param-sub">
                      {param.in} · {typeLabel}
                    </span>
                  </div>
                  <div className="ops-param-control">
                    {Array.isArray(resolved?.enum) ? (
                      <Select
                        allowClear
                        size="small"
                        style={{ width: "100%" }}
                        placeholder={param.description || "请选择"}
                        value={paramValues[key] || undefined}
                        onChange={(value) =>
                          setParamValues((prev) => ({
                            ...prev,
                            [key]: value ?? "",
                          }))
                        }
                        options={resolved.enum.map((val) => ({
                          value: String(val),
                          label: String(val),
                        }))}
                      />
                    ) : (
                      <Input
                        allowClear
                        size="small"
                        placeholder={param.description || `输入 ${param.name}`}
                        value={paramValues[key] ?? ""}
                        onChange={(event) =>
                          setParamValues((prev) => ({
                            ...prev,
                            [key]: event.target.value,
                          }))
                        }
                      />
                    )}
                  </div>
                </div>
              );
            })}
          </div>
        </div>
      ) : null}

      {hasBody ? (
        <div className="ops-tester__section">
          <div className="ops-tester__section-head">
            <span className="ops-inspector-label" style={{ marginBottom: 0 }}>
              请求体（Request Body · JSON）
            </span>
            <Space size={6}>
              <Button size="small" onClick={handleFormatBody}>
                格式化
              </Button>
              <Button size="small" onClick={() => setBodyText(defaultTemplate)}>
                重置模板
              </Button>
            </Space>
          </div>
          <Input.TextArea
            className="ops-body-editor"
            value={bodyText}
            onChange={(event) => setBodyText(event.target.value)}
            autoSize={{ minRows: 4, maxRows: 14 }}
            spellCheck={false}
          />
        </div>
      ) : null}

      <div className="ops-tester__actions">
        <Space wrap size={10}>
          <Button
            type="primary"
            size="small"
            icon={<PlayCircleOutlined />}
            loading={sending}
            onClick={execute}
          >
            Execute
          </Button>
          <Checkbox
            checked={useAuth}
            onChange={(event) => setUseAuth(event.target.checked)}
          >
            携带 Bearer Token
          </Checkbox>
          {useAuth && !normalizeBearerToken(authToken) ? (
            <Typography.Text type="warning" style={{ fontSize: 12 }}>
              当前未设置 Authorize Token，请求将以匿名方式发送
            </Typography.Text>
          ) : null}
        </Space>
        <Space size={6}>
          <Button size="small" icon={<CopyOutlined />} onClick={handleCopyCurl}>
            复制 cURL
          </Button>
          {resp ? (
            <Button
              size="small"
              icon={<ClearOutlined />}
              onClick={() => {
                setResp(null);
                setExecError("");
              }}
            >
              清空响应
            </Button>
          ) : null}
        </Space>
      </div>

      {execError ? (
        <Alert type="error" showIcon message={execError} />
      ) : null}

      {resp ? (
        <div className="ops-response">
          <div className="ops-response__head">
            <Space wrap size={8}>
              <Tag color={statusTagColor(resp.status)}>
                HTTP {resp.status} {resp.statusText}
              </Tag>
              <Typography.Text code>{ep.method} {resp.url}</Typography.Text>
              <span className="ops-inline-meta">
                {resp.elapsedMs} ms · {formatBytes(resp.sizeBytes)}
              </span>
            </Space>
            <Space size={6}>
              {resp.accessToken ? (
                <Button
                  type="primary"
                  size="small"
                  icon={<LockOutlined />}
                  onClick={() => onApplyToken(resp.accessToken, resp.accessUser)}
                >
                  设为 Authorize Token
                </Button>
              ) : null}
              <Button
                size="small"
                onClick={() => setShowAllHeaders((v) => !v)}
              >
                {showAllHeaders ? "仅看关键头" : `全部响应头 (${resp.headers.length})`}
              </Button>
            </Space>
          </div>
          {keyHeaders.length > 0 ? (
            <div className="ops-headers-box">
              {keyHeaders.map(([key, value]) => (
                <div className="ops-header-line" key={key}>
                  <span className="ops-header-key">{key}:</span>{" "}
                  <span className="ops-header-val">{value}</span>
                </div>
              ))}
            </div>
          ) : null}
          <pre className="api-design-pre ops-resp-pre">
            {resp.body || "（空响应体）"}
          </pre>
        </div>
      ) : null}

      <Collapse
        size="small"
        items={[
          {
            key: "schema",
            label: "响应定义与参数规约",
            children: (
              <div className="ops-spec-body">
                {ep.parameters.length > 0 ? (
                  <Table
                    size="small"
                    pagination={false}
                    rowKey={(row) => `${row.in}-${row.name}`}
                    dataSource={ep.parameters}
                    columns={[
                      { title: "名称", dataIndex: "name" },
                      { title: "位置", dataIndex: "in", width: 80 },
                      {
                        title: "必填",
                        width: 64,
                        render: (_, r) => (r.required ? "是" : "否"),
                      },
                      {
                        title: "类型",
                        width: 150,
                        render: (_, r) =>
                          r.schema?.type || r.schema?.$ref?.split("/").pop() || "-",
                      },
                    ]}
                  />
                ) : null}
                <pre className="api-design-pre">
                  {JSON.stringify(ep.responses, null, 2)}
                </pre>
              </div>
            ),
          },
        ]}
      />
    </div>
  );
}

/** 集成 Swagger UI 交互测试与快捷 Authorize 鉴权的 OpenAPI 3.0 调试工作台。 */
export default function ApiSpecPanel() {
  const [spec, setSpec] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [keyword, setKeyword] = useState("");
  const [methodFilter, setMethodFilter] = useState("ALL");
  const [tagFilter, setTagFilter] = useState("ALL");

  // 独立维护调试用 Token，避免测试 401/403 或普通账号时影响当前管理员会话。
  const [messageApi, messageContextHolder] = message.useMessage();
  const [authToken, setAuthToken] = useState(() => getToken() || "");
  const [authLabel, setAuthLabel] = useState(() => getSnapshot().user?.username || "");
  const [authModalOpen, setAuthModalOpen] = useState(false);
  const [manualToken, setManualToken] = useState("");
  const [loginUser, setLoginUser] = useState("用户A");
  const [loginPassword, setLoginPassword] = useState("");
  const [issuing, setIssuing] = useState(false);
  const [authError, setAuthError] = useState("");

  async function load() {
    setLoading(true);
    setError("");
    try {
      setSpec(await fetchOpenApiSpec());
    } catch (failure) {
      setError(failure?.message || "无法读取接口规约");
    } finally {
      setLoading(false);
    }
  }

  useEffect(() => {
    load();
  }, []);

  const jwtInfo = useMemo(() => decodeJwtPayload(authToken), [authToken]);
  const isAuthorized = Boolean(normalizeBearerToken(authToken));
  const sessionToken = getToken() || "";
  const usingSessionToken = Boolean(
    sessionToken && normalizeBearerToken(authToken) === normalizeBearerToken(sessionToken),
  );
  const schemas = spec?.components?.schemas || {};

  const endpoints = useMemo(() => {
    const list = [];
    const paths = spec?.paths || {};
    Object.entries(paths).forEach(([path, methods]) => {
      Object.entries(methods || {}).forEach(([method, op]) => {
        const upper = method.toUpperCase();
        if (!["GET", "POST", "PUT", "PATCH", "DELETE"].includes(upper)) return;
        list.push({
          key: `${upper} ${path}`,
          method: upper,
          path,
          summary: op.summary || op.operationId || "",
          description: op.description || "",
          tags: op.tags || ["默认"],
          parameters: op.parameters || [],
          requestBody: op.requestBody || null,
          responses: op.responses || {},
        });
      });
    });
    return list.sort(
      (a, b) => a.path.localeCompare(b.path) || a.method.localeCompare(b.method),
    );
  }, [spec]);

  const tags = useMemo(() => {
    const set = new Set();
    endpoints.forEach((ep) => ep.tags.forEach((t) => set.add(t)));
    return [...set].sort();
  }, [endpoints]);

  const filtered = useMemo(() => {
    const kw = keyword.trim().toLowerCase();
    return endpoints.filter((ep) => {
      if (methodFilter !== "ALL" && ep.method !== methodFilter) return false;
      if (tagFilter !== "ALL" && !ep.tags.includes(tagFilter)) return false;
      if (!kw) return true;
      return (
        ep.path.toLowerCase().includes(kw) ||
        ep.summary.toLowerCase().includes(kw) ||
        ep.tags.some((t) => t.toLowerCase().includes(kw))
      );
    });
  }, [endpoints, keyword, methodFilter, tagFilter]);

  function applyToken(token, label = "", hint = "已更新 Authorize Token") {
    const clean = normalizeBearerToken(token);
    setAuthToken(clean);
    setManualToken(clean);
    setAuthError("");
    if (clean) {
      const info = decodeJwtPayload(clean);
      const displayName = label || info?.username || info?.sub || "";
      setAuthLabel(displayName);
      const who = displayName ? `（${displayName}）` : "";
      messageApi.success(`${hint}${who}`);
    } else {
      setAuthLabel("");
      messageApi.success("已清除 Authorize 鉴权");
    }
  }

  function fillSessionToken() {
    const current = getToken();
    if (!current) {
      messageApi.warning("当前浏览器没有已登录的会话 Token");
      return;
    }
    applyToken(current, getSnapshot().user?.username || "", "已填入当前会话 Token");
  }

  async function issueTestToken() {
    if (!loginUser.trim() || !loginPassword.trim()) {
      setAuthError("请输入用户名和密码");
      return;
    }
    setIssuing(true);
    setAuthError("");
    try {
      const response = await fetch(`${API_BASE_URL}/api/v1/users/login`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          username: loginUser.trim(),
          password: loginPassword,
        }),
      });
      const body = await response.json().catch(() => ({}));
      if (!response.ok || !body.accessToken) {
        throw new Error(body?.message || `登录失败（HTTP ${response.status}）`);
      }
      applyToken(body.accessToken, body.user?.username || loginUser.trim(), "已签发并填入测试 Token");
      setLoginPassword("");
      setAuthModalOpen(false);
    } catch (err) {
      setAuthError(err?.message || "获取测试 Token 失败");
    } finally {
      setIssuing(false);
    }
  }

  function openAuthorizeModal() {
    setManualToken(authToken);
    setAuthError("");
    setAuthModalOpen(true);
  }

  async function copySpec() {
    try {
      await navigator.clipboard.writeText(JSON.stringify(spec, null, 2));
      messageApi.success("已复制 OpenAPI JSON");
    } catch {
      messageApi.error("复制失败，请展开下方 JSON 手动复制");
    }
  }

  if (loading && !spec) {
    return (
      <div className="ops-loading">
        <Spin size="small" />
        <Typography.Text type="secondary">正在读取 OpenAPI 接口规约…</Typography.Text>
      </div>
    );
  }

  const expText =
    jwtInfo?.exp && jwtInfo.exp * 1000 < Date.now() ? " · 已过期" : "";

  return (
    <div className="ops-stack">
      {messageContextHolder}
      {error ? <Alert type="warning" showIcon message={error} /> : null}

      <div className="ops-toolbar">
        <div className="ops-meta-bar ops-meta-bar--flush">
          <span>
            {spec?.info?.title || "EBook API"}{" "}
            {spec?.info?.version ? `v${spec.info.version}` : ""}
          </span>
          <span>OpenAPI {spec?.openapi || "3.0"}</span>
          <span>接口数：{filtered.length} / {endpoints.length}</span>
        </div>
        <Space size={8} wrap>
          <Button
            size="small"
            icon={<CopyOutlined />}
            disabled={!spec}
            onClick={copySpec}
          >
            复制 JSON
          </Button>
          <Button
            size="small"
            icon={<ExportOutlined />}
            onClick={() => {
              const token = normalizeBearerToken(authToken) || getToken() || "";
              const target = token
                ? `http://127.0.0.1:8080/swagger-auth.html#token=${encodeURIComponent(token)}`
                : "http://127.0.0.1:8080/swagger-auth.html";
              window.open(target, "_blank", "noopener,noreferrer");
            }}
          >
            独立 Swagger UI
          </Button>
          <Button
            size="small"
            icon={<ReloadOutlined />}
            loading={loading}
            onClick={load}
          >
            刷新
          </Button>
        </Space>
      </div>

      <div className="ops-auth-bar">
        <div className="ops-auth-bar__status">
          <span
            className={`ops-dot${isAuthorized ? " ops-dot--up" : " ops-dot--down"}`}
          />
          {isAuthorized ? (
            <span className="ops-auth-bar__text">
              已授权：<strong>{authLabel || jwtInfo?.username || jwtInfo?.sub || "Bearer JWT"}</strong>
              {jwtInfo?.role ? ` (${jwtInfo.role})` : ""}
              {usingSessionToken ? " · 当前会话" : " · 自定义测试"}
              {expText}
            </span>
          ) : (
            <span className="ops-auth-bar__text">未授权（匿名调试模式）</span>
          )}
        </div>
        <Space size={8} wrap>
          {!usingSessionToken && sessionToken ? (
            <Button size="small" onClick={fillSessionToken}>
              填入当前会话
            </Button>
          ) : null}
          {isAuthorized ? (
            <Button
              size="small"
              icon={<UnlockOutlined />}
              onClick={() => applyToken("")}
            >
              清除鉴权
            </Button>
          ) : null}
          <Button
            size="small"
            type={isAuthorized ? "default" : "primary"}
            icon={<LockOutlined />}
            onClick={openAuthorizeModal}
          >
            Authorize
          </Button>
        </Space>
      </div>

      <Space wrap size={8}>
        <Input
          allowClear
          size="small"
          style={{ width: 260 }}
          prefix={<SearchOutlined />}
          placeholder="搜索路径或接口说明"
          value={keyword}
          onChange={(e) => setKeyword(e.target.value)}
        />
        <Select
          size="small"
          style={{ width: 120 }}
          value={methodFilter}
          onChange={setMethodFilter}
          options={["ALL", "GET", "POST", "PUT", "PATCH", "DELETE"].map(
            (m) => ({
              value: m,
              label: m === "ALL" ? "全部方法" : m,
            }),
          )}
        />
        <Select
          size="small"
          style={{ width: 180 }}
          value={tagFilter}
          onChange={setTagFilter}
          options={[
            { value: "ALL", label: "全部模块" },
            ...tags.map((t) => ({ value: t, label: t })),
          ]}
        />
      </Space>

      {filtered.length === 0 ? (
        <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="无匹配接口" />
      ) : (
        <Collapse
          size="small"
          items={filtered.map((ep) => ({
            key: ep.key,
            label: (
              <div className="ops-spec-label">
                <Tag
                  color={METHOD_COLOR[ep.method] || "default"}
                  className="ops-spec-method"
                >
                  {ep.method}
                </Tag>
                <Typography.Text code>{ep.path}</Typography.Text>
                {ep.summary ? (
                  <Typography.Text type="secondary" className="ops-spec-summary">
                    {ep.summary}
                  </Typography.Text>
                ) : null}
              </div>
            ),
            children: (
              <EndpointWorkbench
                ep={ep}
                schemas={schemas}
                authToken={authToken}
                onApplyToken={(token, user) => applyToken(token, user)}
                messageApi={messageApi}
              />
            ),
          }))}
        />
      )}

      {spec ? (
        <Collapse
          size="small"
          items={[
            {
              key: "raw",
              label: "查看完整 OpenAPI JSON",
              children: (
                <pre className="api-design-pre ops-raw-pre">
                  {JSON.stringify(spec, null, 2)}
                </pre>
              ),
            },
          ]}
        />
      ) : null}

      <Modal
        open={authModalOpen}
        title="Authorize（Bearer JWT 快捷配置）"
        onCancel={() => setAuthModalOpen(false)}
        footer={[
          <Button
            key="clear"
            onClick={() => {
              applyToken("");
              setAuthModalOpen(false);
            }}
          >
            清除鉴权
          </Button>,
          <Button
            key="session"
            onClick={() => {
              fillSessionToken();
              setAuthModalOpen(false);
            }}
          >
            填入当前会话 Token
          </Button>,
          <Button
            key="save"
            type="primary"
            onClick={() => {
              applyToken(manualToken, "", "已应用手动填入的 Token");
              setAuthModalOpen(false);
            }}
          >
            应用 Token
          </Button>,
        ]}
      >
        <div className="ops-auth-modal">
          <div className="ops-auth-modal__block">
            <div className="ops-inspector-label">方式一：使用账号签发测试 Token（不影响当前后台登录）</div>
            <Space wrap size={6} style={{ marginBottom: 8 }}>
              {["admin", "用户A", "用户B"].map((name) => (
                <Button
                  key={name}
                  size="small"
                  onClick={() => setLoginUser(name)}
                >
                  {name}
                </Button>
              ))}
            </Space>
            <div className="ops-auth-login-row">
              <Input
                size="small"
                placeholder="用户名"
                value={loginUser}
                onChange={(e) => setLoginUser(e.target.value)}
              />
              <Input.Password
                size="small"
                placeholder="密码"
                value={loginPassword}
                onChange={(e) => setLoginPassword(e.target.value)}
                onPressEnter={issueTestToken}
              />
              <Button
                size="small"
                type="primary"
                loading={issuing}
                onClick={issueTestToken}
              >
                获取并填入
              </Button>
            </div>
            {authError ? (
              <Alert
                type="error"
                showIcon
                message={authError}
                style={{ marginTop: 8 }}
              />
            ) : null}
          </div>

          <div className="ops-auth-modal__block">
            <div className="ops-inspector-label">方式二：手动粘贴 Bearer Token（支持自动去除 Bearer 前缀）</div>
            <Input.TextArea
              rows={4}
              value={manualToken}
              onChange={(e) => setManualToken(e.target.value)}
              placeholder="粘贴 JWT accessToken"
              spellCheck={false}
            />
          </div>
        </div>
      </Modal>
    </div>
  );
}
