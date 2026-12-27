import { ExportOutlined, ReloadOutlined, SyncOutlined } from "@ant-design/icons";
import { Alert, Button, Card, Checkbox, Empty, message, Select, Space, Spin, Table, Tag, Typography } from "antd";
import { useEffect, useMemo, useRef, useState } from "react";
import { useNavigate } from "react-router-dom";
import { fetchRecommendedBooks } from "../api/backendApi";
import { fetchArchitectureConsoles, fetchArchitectureGraph, syncArchitectureGraph } from "../api/orderApi";

const VIEW_W = 920;
const VIEW_H = 540;

function computeInitialPositions(users, books) {
  const pos = {};
  const cx = VIEW_W / 2;
  const cy = VIEW_H / 2;
  const userRadius = Math.min(134, Math.max(84, users.length * 17));
  users.forEach((user, idx) => {
    const angle = (idx / Math.max(users.length, 1)) * Math.PI * 2 - Math.PI / 2;
    pos[`u:${user.username}`] = {
      x: cx + Math.cos(angle) * userRadius,
      y: cy + Math.sin(angle) * userRadius
    };
  });
  const bookRadiusX = 380;
  const bookRadiusY = 230;
  books.forEach((book, idx) => {
    const angle = (idx / Math.max(books.length, 1)) * Math.PI * 2 - Math.PI / 2;
    pos[`b:${book.bookId}`] = {
      x: cx + Math.cos(angle) * bookRadiusX,
      y: cy + Math.sin(angle) * bookRadiusY
    };
  });
  return pos;
}

function computeHopDistances(focusUsername, friendships) {
  const dist = {};
  if (!focusUsername) return dist;
  const adj = {};
  friendships.forEach(({ source, target }) => {
    if (!adj[source]) adj[source] = [];
    if (!adj[target]) adj[target] = [];
    adj[source].push(target);
    adj[target].push(source);
  });
  const queue = [focusUsername];
  dist[focusUsername] = 0;
  while (queue.length > 0) {
    const cur = queue.shift();
    for (const next of adj[cur] || []) {
      if (dist[next] === undefined) {
        dist[next] = dist[cur] + 1;
        queue.push(next);
      }
    }
  }
  return dist;
}

function shortLabel(text, maxUnits = 14) {
  const raw = String(text || "");
  let units = 0;
  let result = "";
  for (const ch of raw) {
    const w = ch.charCodeAt(0) > 127 ? 2 : 1;
    if (units + w > maxUnits) {
      return `${result}…`;
    }
    units += w;
    result += ch;
  }
  return result;
}

/** 管理员 Neo4j 图谱关系可视化面板：支持聚焦用户跳数高亮、节点拖拽、推荐预览与关系明细。 */
export default function OpsGraphPanel() {
  const navigate = useNavigate();
  const svgRef = useRef(null);
  const draggingRef = useRef(null);

  const [messageApi, messageContextHolder] = message.useMessage();
  const [graph, setGraph] = useState(null);
  const [positions, setPositions] = useState({});
  const [loading, setLoading] = useState(true);
  const [syncing, setSyncing] = useState(false);
  const [error, setError] = useState("");
  const [focusUser, setFocusUser] = useState("ALL");
  const [selectedNode, setSelectedNode] = useState(null);
  const [showFriends, setShowFriends] = useState(true);
  const [showPurchases, setShowPurchases] = useState(true);
  const [showTables, setShowTables] = useState(false);
  const [recs, setRecs] = useState([]);
  const [recsLoading, setRecsLoading] = useState(false);

  async function load() {
    setLoading(true);
    setError("");
    try {
      const data = await fetchArchitectureGraph();
      setGraph(data);
      setPositions(computeInitialPositions(data.users || [], data.books || []));
      if ((data.users || []).some((u) => u.username === "用户A")) {
        setFocusUser((prev) => (prev === "ALL" ? "用户A" : prev));
        setSelectedNode((prev) => prev || { type: "user", id: "用户A" });
      }
    } catch (failure) {
      setError(failure?.message || "无法读取 Neo4j 图谱数据");
    } finally {
      setLoading(false);
    }
  }

  async function handleOpenNeo4j() {
    try {
      const consoles = await fetchArchitectureConsoles();
      const neo = consoles.find((item) => item.key === "neo4j");
      if (!neo) throw new Error("未找到 Neo4j 控制台配置");
      if (neo.password) {
        try {
          await navigator.clipboard.writeText(neo.password);
          messageApi.success("已复制 Neo4j 密码，打开后直接粘贴即可登录");
        } catch {
          messageApi.warning(`自动复制失败，密码为：${neo.password}`);
        }
      }
      window.open(neo.url, "_blank", "noopener,noreferrer");
    } catch (failure) {
      messageApi.error(failure?.message || "无法获取 Neo4j 控制台地址");
    }
  }

  async function handleSync() {
    setSyncing(true);
    setError("");
    try {
      const summary = await syncArchitectureGraph();
      messageApi.success(
        `已同步：用户 ${summary.userCount} · 图书 ${summary.bookCount} · 购书边 ${summary.purchaseCount}`
      );
      await load();
    } catch (failure) {
      setError(failure?.message || "同步业务数据到 Neo4j 失败");
    } finally {
      setSyncing(false);
    }
  }

  useEffect(() => {
    load();
  }, []);

  useEffect(() => {
    if (!selectedNode || selectedNode.type !== "user") {
      setRecs([]);
      return undefined;
    }
    let active = true;
    setRecsLoading(true);
    fetchRecommendedBooks(6, selectedNode.id)
      .then((list) => {
        if (active) setRecs(Array.isArray(list) ? list : []);
      })
      .catch(() => {
        if (active) setRecs([]);
      })
      .finally(() => {
        if (active) setRecsLoading(false);
      });
    return () => {
      active = false;
    };
  }, [selectedNode]);

  const users = graph?.users || [];
  const books = graph?.books || [];
  const friendships = graph?.friendships || [];
  const purchases = graph?.purchases || [];

  const activeFocus = focusUser !== "ALL" ? focusUser : null;
  const hops = useMemo(
    () => computeHopDistances(activeFocus, friendships),
    [activeFocus, friendships]
  );

  const booksPurchasedByFocus = useMemo(() => {
    const set = new Set();
    if (!activeFocus) return set;
    purchases.forEach((edge) => {
      if (edge.username === activeFocus) set.add(edge.bookId);
    });
    return set;
  }, [activeFocus, purchases]);

  const booksRecommendedForFocus = useMemo(() => {
    const set = new Set();
    if (!activeFocus) return set;
    purchases.forEach((edge) => {
      const h = hops[edge.username];
      if ((h === 1 || h === 2) && !booksPurchasedByFocus.has(edge.bookId)) {
        set.add(edge.bookId);
      }
    });
    return set;
  }, [activeFocus, hops, booksPurchasedByFocus]);

  function toSvgPoint(event) {
    const svg = svgRef.current;
    if (!svg) return null;
    const rect = svg.getBoundingClientRect();
    if (!rect.width || !rect.height) return null;
    return {
      x: Math.max(40, Math.min(VIEW_W - 40, ((event.clientX - rect.left) / rect.width) * VIEW_W)),
      y: Math.max(26, Math.min(VIEW_H - 26, ((event.clientY - rect.top) / rect.height) * VIEW_H))
    };
  }

  function onPointerMove(event) {
    if (!draggingRef.current) return;
    const pt = toSvgPoint(event);
    if (!pt) return;
    const key = draggingRef.current;
    setPositions((prev) => ({ ...prev, [key]: pt }));
  }

  function onPointerUp() {
    draggingRef.current = null;
  }

  function startDrag(key, node, event) {
    event.stopPropagation();
    event.currentTarget.setPointerCapture?.(event.pointerId);
    draggingRef.current = key;
    setSelectedNode(node);
    if (node.type === "user") {
      setFocusUser(node.id);
    }
  }

  function getUserTone(username) {
    if (!activeFocus) return "default";
    const d = hops[username];
    if (d === 0) return "focus";
    if (d === 1) return "hop1";
    if (d === 2) return "hop2";
    return "dim";
  }

  function getBookTone(bookId) {
    if (!activeFocus) return "default";
    if (booksPurchasedByFocus.has(bookId)) return "owned";
    if (booksRecommendedForFocus.has(bookId)) return "rec";
    return "dim";
  }

  const selectedUserObj =
    selectedNode?.type === "user"
      ? users.find((item) => item.username === selectedNode.id)
      : null;
  const selectedBookObj =
    selectedNode?.type === "book"
      ? books.find((item) => item.bookId === selectedNode.id)
      : null;

  const selectedUserFriends = useMemo(() => {
    if (!selectedUserObj) return { hop1: [], hop2: [] };
    const localHops = computeHopDistances(selectedUserObj.username, friendships);
    return {
      hop1: users.filter((u) => localHops[u.username] === 1).map((u) => u.username),
      hop2: users.filter((u) => localHops[u.username] === 2).map((u) => u.username)
    };
  }, [selectedUserObj, users, friendships]);

  const selectedUserBooks = useMemo(() => {
    if (!selectedUserObj) return [];
    return purchases.filter((p) => p.username === selectedUserObj.username);
  }, [selectedUserObj, purchases]);

  const selectedBookBuyers = useMemo(() => {
    if (!selectedBookObj) return [];
    return purchases.filter((p) => p.bookId === selectedBookObj.bookId).map((p) => p.username);
  }, [selectedBookObj, purchases]);

  if (loading && !graph) {
    return (
      <div className="ops-loading">
        <Spin size="small" />
        <Typography.Text type="secondary">正在加载 Neo4j 图谱关系…</Typography.Text>
      </div>
    );
  }

  return (
    <div className="ops-stack">
      {messageContextHolder}
      {error ? <Alert type="warning" showIcon message={error} /> : null}

      <div className="ops-toolbar">
        <Space wrap size={12}>
          <Select
            size="small"
            style={{ width: 160 }}
            value={focusUser}
            onChange={(value) => {
              setFocusUser(value);
              if (value !== "ALL") setSelectedNode({ type: "user", id: value });
            }}
            options={[
              { value: "ALL", label: "全部节点视角" },
              ...users.map((u) => ({ value: u.username, label: `聚焦：${u.username}` }))
            ]}
          />
          <Checkbox checked={showFriends} onChange={(e) => setShowFriends(e.target.checked)}>
            好友关系
          </Checkbox>
          <Checkbox checked={showPurchases} onChange={(e) => setShowPurchases(e.target.checked)}>
            购书关系
          </Checkbox>
          <Checkbox checked={showTables} onChange={(e) => setShowTables(e.target.checked)}>
            明细表格
          </Checkbox>
        </Space>
        <Space size={10}>
          <span className="ops-inline-meta">
            用户 {graph?.summary?.userCount ?? 0} · 图书 {graph?.summary?.bookCount ?? 0} · 好友边 {graph?.summary?.friendshipCount ?? 0} · 购书边 {graph?.summary?.purchaseCount ?? 0}
          </span>
          <Button size="small" icon={<ExportOutlined />} onClick={handleOpenNeo4j}>
            Neo4j Browser
          </Button>
          <Button size="small" icon={<SyncOutlined />} loading={syncing} onClick={handleSync}>
            同步业务数据
          </Button>
          <Button size="small" icon={<ReloadOutlined />} loading={loading} onClick={load}>
            刷新
          </Button>
        </Space>
      </div>

      <div className="ops-graph-layout">
        <div className="ops-graph-canvas-wrap">
          <div className="ops-graph-legend">
            <span><i className="legend-dot legend-dot--focus" />聚焦用户</span>
            <span><i className="legend-dot legend-dot--hop1" />1度好友</span>
            <span><i className="legend-dot legend-dot--hop2" />2度好友</span>
            <span><i className="legend-rect legend-rect--rec" />候选推荐书</span>
            <span><i className="legend-line" />FRIEND_OF</span>
            <span><i className="legend-line legend-line--dashed" />PURCHASED</span>
          </div>
          {users.length === 0 && books.length === 0 ? (
            <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无图谱数据" />
          ) : (
            <svg
              ref={svgRef}
              className="ops-graph-svg"
              viewBox={`0 0 ${VIEW_W} ${VIEW_H}`}
              onPointerMove={onPointerMove}
              onPointerUp={onPointerUp}
              onPointerLeave={onPointerUp}
            >
              {showPurchases &&
                purchases.map((edge) => {
                  const p1 = positions[`u:${edge.username}`];
                  const p2 = positions[`b:${edge.bookId}`];
                  if (!p1 || !p2) return null;
                  const h = hops[edge.username];
                  const active =
                    !activeFocus ||
                    edge.username === activeFocus ||
                    ((h === 1 || h === 2) && !booksPurchasedByFocus.has(edge.bookId));
                  return (
                    <line
                      key={`p-${edge.username}-${edge.bookId}`}
                      x1={p1.x}
                      y1={p1.y}
                      x2={p2.x}
                      y2={p2.y}
                      className={`graph-edge graph-edge--purchase${active ? "" : " graph-edge--dim"}`}
                    />
                  );
                })}

              {showFriends &&
                friendships.map((edge) => {
                  const p1 = positions[`u:${edge.source}`];
                  const p2 = positions[`u:${edge.target}`];
                  if (!p1 || !p2) return null;
                  const h1 = hops[edge.source];
                  const h2 = hops[edge.target];
                  const active =
                    !activeFocus ||
                    (h1 !== undefined && h2 !== undefined && Math.max(h1, h2) <= 2);
                  return (
                    <line
                      key={`f-${edge.source}-${edge.target}`}
                      x1={p1.x}
                      y1={p1.y}
                      x2={p2.x}
                      y2={p2.y}
                      className={`graph-edge graph-edge--friend${active ? "" : " graph-edge--dim"}`}
                    />
                  );
                })}

              {books.map((book) => {
                const key = `b:${book.bookId}`;
                const pt = positions[key];
                if (!pt) return null;
                const tone = getBookTone(book.bookId);
                const selected = selectedNode?.type === "book" && selectedNode.id === book.bookId;
                return (
                  <g
                    key={key}
                    transform={`translate(${pt.x}, ${pt.y})`}
                    className={`graph-node graph-node--book graph-node--${tone}${selected ? " graph-node--selected" : ""}`}
                    onPointerDown={(e) => startDrag(key, { type: "book", id: book.bookId }, e)}
                  >
                    <title>{`${book.title}（#${book.bookId} · ${book.buyerCount} 人已购）`}</title>
                    <rect x={-62} y={-14} width={124} height={28} rx={2} />
                    <text textAnchor="middle" dominantBaseline="central">
                      {shortLabel(book.title, 15)}
                    </text>
                  </g>
                );
              })}

              {users.map((user) => {
                const key = `u:${user.username}`;
                const pt = positions[key];
                if (!pt) return null;
                const tone = getUserTone(user.username);
                const selected = selectedNode?.type === "user" && selectedNode.id === user.username;
                return (
                  <g
                    key={key}
                    transform={`translate(${pt.x}, ${pt.y})`}
                    className={`graph-node graph-node--user graph-node--${tone}${selected ? " graph-node--selected" : ""}`}
                    onPointerDown={(e) => startDrag(key, { type: "user", id: user.username }, e)}
                  >
                    <title>{`${user.username}（${user.level} · 好友 ${user.friendCount} · 已购 ${user.purchaseCount}）`}</title>
                    <circle r={24} />
                    <text textAnchor="middle" dominantBaseline="central">
                      {shortLabel(user.username, 7)}
                    </text>
                  </g>
                );
              })}
            </svg>
          )}
        </div>

        <Card size="small" className="ops-graph-inspector" title="节点详情">
          {selectedUserObj ? (
            <div className="ops-inspector-body">
              <div className="ops-inspector-title">
                <span>{selectedUserObj.username}</span>
                <Tag>{selectedUserObj.level}</Tag>
              </div>
              {selectedUserObj.signature ? (
                <div className="ops-inspector-sub">{selectedUserObj.signature}</div>
              ) : null}
              <div className="ops-inspector-kv">
                <span>数据库账号：{selectedUserObj.inMysql ? "已同步" : "未同步"}</span>
                <span>1度好友：{selectedUserFriends.hop1.join("、") || "无"}</span>
                <span>2度好友：{selectedUserFriends.hop2.join("、") || "无"}</span>
                <span>
                  已购图书（{selectedUserBooks.length}）：
                  {selectedUserBooks.map((b) => `#${b.bookId}`).join("、") || "无"}
                </span>
              </div>
              <div className="ops-inspector-section">
                <div className="ops-inspector-label">1~2度推荐预览</div>
                {recsLoading ? (
                  <Spin size="small" />
                ) : recs.length === 0 ? (
                  <Typography.Text type="secondary">暂无推荐结果</Typography.Text>
                ) : (
                  <div className="ops-inspector-list">
                    {recs.map((item) => (
                      <div
                        className="ops-inspector-item"
                        key={item.bookId}
                        role="button"
                        tabIndex={0}
                        onClick={() => navigate(`/books/${item.bookId}`)}
                        onKeyDown={(e) => e.key === "Enter" && navigate(`/books/${item.bookId}`)}
                      >
                        <span className="ops-inspector-item__title">{item.title}</span>
                        <span className="ops-inspector-item__meta">
                          {item.friendPurchaseCount} 人 · {(item.friendUsernames || []).join("、")}
                        </span>
                      </div>
                    ))}
                  </div>
                )}
              </div>
            </div>
          ) : selectedBookObj ? (
            <div className="ops-inspector-body">
              <div className="ops-inspector-title">
                <span>{selectedBookObj.title}</span>
              </div>
              <div className="ops-inspector-kv">
                <span>书号：#{selectedBookObj.bookId}</span>
                <span>作者：{selectedBookObj.author || "-"}</span>
                <span>分类：{selectedBookObj.category || "-"}</span>
                <span>价格：￥{Number(selectedBookObj.price || 0).toFixed(2)}</span>
                <span>已购用户（{selectedBookBuyers.length}）：{selectedBookBuyers.join("、") || "无"}</span>
              </div>
              <Button size="small" type="primary" onClick={() => navigate(`/books/${selectedBookObj.bookId}`)}>
                打开图书详情
              </Button>
            </div>
          ) : (
            <Typography.Text type="secondary">点击画布中的用户或图书节点查看详情，可拖动节点调整布局。</Typography.Text>
          )}
        </Card>
      </div>

      {showTables ? (
        <div className="ops-two-col">
          <Card size="small" title="好友关系明细（FRIEND_OF）">
            <Table
              size="small"
              pagination={{ pageSize: 8 }}
              rowKey={(row) => `${row.source}-${row.target}`}
              dataSource={friendships}
              columns={[
                { title: "用户 1", dataIndex: "source" },
                { title: "关系", render: () => "FRIEND_OF", width: 110 },
                { title: "用户 2", dataIndex: "target" }
              ]}
            />
          </Card>
          <Card size="small" title="购书关系明细（PURCHASED）">
            <Table
              size="small"
              pagination={{ pageSize: 8 }}
              rowKey={(row) => `${row.username}-${row.bookId}`}
              dataSource={purchases}
              columns={[
                { title: "用户", dataIndex: "username", width: 100 },
                { title: "书号", dataIndex: "bookId", width: 70 },
                { title: "书名", dataIndex: "title", ellipsis: true }
              ]}
            />
          </Card>
        </div>
      ) : null}
    </div>
  );
}
