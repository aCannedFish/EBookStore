import { DeleteOutlined, ReloadOutlined } from "@ant-design/icons";
import { Alert, Button, Card, message, Spin, Table, Tag, Typography } from "antd";
import { useEffect, useState } from "react";
import { clearAllBookCache, fetchArchitectureOverview } from "../api/orderApi";

const JOB_STATUS_COLOR = {
  SUCCEEDED: "green",
  FAILED: "red",
  PROCESSING: "blue",
  QUEUED: "default"
};

/** 运维服务总览：实时探测 7 个基础设施组件、缓存命中率、分类分布与异步订单任务。 */
export default function OpsOverviewPanel() {
  const [data, setData] = useState(null);
  const [loading, setLoading] = useState(true);
  const [clearing, setClearing] = useState(false);
  const [error, setError] = useState("");

  async function load() {
    setLoading(true);
    setError("");
    try {
      setData(await fetchArchitectureOverview());
    } catch (failure) {
      setError(failure?.message || "无法读取服务总览");
    } finally {
      setLoading(false);
    }
  }

  useEffect(() => {
    load();
  }, []);

  async function handleClearCache() {
    setClearing(true);
    try {
      const result = await clearAllBookCache();
      message.success(`已清空 ${result.cleared ?? 0} 个图书缓存键`);
      await load();
    } catch (failure) {
      message.error(failure?.message || "清空缓存失败");
    } finally {
      setClearing(false);
    }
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
      {error ? <Alert type="warning" showIcon message={error} /> : null}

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
