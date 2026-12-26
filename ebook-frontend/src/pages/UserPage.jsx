import { LogoutOutlined, UserAddOutlined, UserDeleteOutlined, UserOutlined } from "@ant-design/icons";
import { Alert, Avatar, Button, Empty, Input, Select, Space, Spin, Typography } from "antd";
import { useEffect, useState } from "react";
import { Form as RouterForm, useActionData, useLoaderData, useSubmit } from "react-router-dom";
import { addFriend, fetchSocialCircle, removeFriend } from "../api/backendApi";
import { clearSavedScrollPositions } from "../components/DashboardLayout";
import { clearRecommendationCache } from "../components/FriendRecommendations";
import { setPageSearch, updateUserProfile } from "../data/appStore";
import { requireAuthSnapshot } from "../routes/authRouteHandlers";

export async function userLoader() {
  const snapshot = requireAuthSnapshot();
  return {
    user: snapshot.user,
    username: snapshot.user.username,
    search: snapshot.searchByPage.user
  };
}

export async function userAction({ request }) {
  requireAuthSnapshot();
  const formData = await request.formData();
  const intent = String(formData.get("intent") || "");
  if (intent === "set-search") {
    setPageSearch("user", String(formData.get("value") || ""));
    return null;
  }

  if (intent === "update-profile") {
    const username = String(formData.get("username") || "").trim();
    const email = String(formData.get("email") || "").trim();
    const signature = String(formData.get("signature") || "").trim();

    if (!username || !email) {
      return {
        status: "error",
        message: "用户名和邮箱不能为空。"
      };
    }

    try {
      await updateUserProfile({ username, email, signature });
      clearRecommendationCache();
      return {
        status: "success",
        message: "个人信息已更新。"
      };
    } catch (error) {
      return {
        status: "error",
        message: error?.message || "更新失败，请稍后再试。"
      };
    }
  }

  return null;
}

// 用户中心页：展示并允许编辑当前登录账户资料与真实书友圈关系。
function UserPage({ user, username, actionData, onLogout }) {
  const [social, setSocial] = useState(null);
  const [socialLoading, setSocialLoading] = useState(true);
  const [socialError, setSocialError] = useState("");
  const [socialBusy, setSocialBusy] = useState("");
  const [selectedCandidate, setSelectedCandidate] = useState(null);

  useEffect(() => {
    let active = true;
    setSocialLoading(true);
    fetchSocialCircle()
      .then((data) => {
        if (active) {
          setSocial(data);
          setSocialError("");
        }
      })
      .catch((error) => {
        if (active) {
          setSocialError(error?.message || "无法读取书友关系");
        }
      })
      .finally(() => {
        if (active) {
          setSocialLoading(false);
        }
      });
    return () => {
      active = false;
    };
  }, [username]);

  async function handleAddFriend(target) {
    const targetName = target || selectedCandidate;
    if (!targetName) return;
    setSocialBusy(targetName);
    setSocialError("");
    try {
      const updated = await addFriend(targetName);
      setSocial(updated);
      setSelectedCandidate(null);
      clearRecommendationCache();
    } catch (error) {
      setSocialError(error?.message || "添加书友失败");
    } finally {
      setSocialBusy("");
    }
  }

  async function handleRemoveFriend(targetName) {
    setSocialBusy(targetName);
    setSocialError("");
    try {
      const updated = await removeFriend(targetName);
      setSocial(updated);
      clearRecommendationCache();
    } catch (error) {
      setSocialError(error?.message || "解除好友失败");
    } finally {
      setSocialBusy("");
    }
  }

  const friends = social?.friends || [];
  const secondDegree = social?.secondDegree || [];
  const candidates = social?.candidates || [];

  return (
    <section className="page card" aria-label="用户信息页面">
      <header className="page__header">
        <Typography.Title level={3} className="page__title">个人资料</Typography.Title>
        <Space size={8}>
          <Button danger icon={<LogoutOutlined />} onClick={onLogout}>退出登录</Button>
          <Button type="primary" htmlType="submit" form="profile-form">保存修改</Button>
        </Space>
      </header>

      <section className="page__section" aria-label="基本信息">
        <div className="profile-identity">
          <Avatar size={44} shape="square" icon={<UserOutlined />} className="profile-identity__avatar" />
          <div className="profile-identity__meta">
            <div className="profile-identity__name">{username}</div>
            <div className="profile-identity__sub">
              {user.email} · {user.level}
              {typeof social?.purchasedCount === "number" ? ` · 已购 ${social.purchasedCount} 本` : ""}
            </div>
          </div>
        </div>
        <RouterForm id="profile-form" method="post" className="profile-form">
          <input type="hidden" name="intent" value="update-profile" />
          <Space orientation="vertical" size={12} className="profile-form__stack">
            <div className="profile-form__field">
              <Typography.Text type="secondary">用户名</Typography.Text>
              <Input name="username" defaultValue={username} required />
            </div>
            <div className="profile-form__field">
              <Typography.Text type="secondary">邮箱</Typography.Text>
              <Input name="email" type="email" defaultValue={user.email} required />
            </div>
            <div className="profile-form__field">
              <Typography.Text type="secondary">个性签名</Typography.Text>
              <Input.TextArea
                name="signature"
                defaultValue={user.signature || ""}
                placeholder="介绍一下自己吧"
                autoSize={{ minRows: 3, maxRows: 6 }}
              />
            </div>
            <div className="profile-form__field">
              <Typography.Text type="secondary">会员等级</Typography.Text>
              <Typography.Text strong>{user.level}</Typography.Text>
            </div>
          </Space>
          {actionData?.message && (
            <Alert
              type={actionData.status === "error" ? "error" : "success"}
              message={actionData.message}
              showIcon
            />
          )}
        </RouterForm>
      </section>

      <section className="page__section social-section" aria-label="我的书友圈">
        <div className="social-section__header">
          <Typography.Title level={4} className="social-section__title">
            我的书友圈
          </Typography.Title>
          <Space size={8} wrap>
            <Select
              allowClear
              showSearch
              optionFilterProp="label"
              placeholder="选择其他用户添加为书友"
              style={{ width: 220 }}
              value={selectedCandidate}
              onChange={setSelectedCandidate}
              disabled={candidates.length === 0 || Boolean(socialBusy)}
              options={candidates.map((item) => ({
                value: item.username,
                label: `${item.username}（${item.level}）`
              }))}
            />
            <Button
              type="primary"
              icon={<UserAddOutlined />}
              disabled={!selectedCandidate || Boolean(socialBusy)}
              loading={Boolean(selectedCandidate) && socialBusy === selectedCandidate}
              onClick={() => handleAddFriend()}
            >
              加为书友
            </Button>
          </Space>
        </div>

        {socialError ? <Alert type="warning" showIcon message={socialError} className="u-mt-14" /> : null}

        {socialLoading ? (
          <div className="social-section__loading">
            <Spin size="small" />
            <Typography.Text type="secondary">加载书友关系…</Typography.Text>
          </div>
        ) : (
          <div className="social-columns">
            <div className="social-block">
              <div className="social-block__head">
                <span className="social-block__title">我的书友</span>
                <span className="social-block__count">{friends.length}</span>
              </div>
              {friends.length === 0 ? (
                <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂未添加书友" />
              ) : (
                <div className="social-list">
                  {friends.map((friend) => (
                    <div className="social-row" key={friend.username}>
                      <div className="social-row__main">
                        <div className="social-row__name">{friend.username}</div>
                        <div className="social-row__meta">
                          {friend.level} · 已购 {friend.purchasedCount} 本
                          {friend.signature ? ` · ${friend.signature}` : ""}
                        </div>
                      </div>
                      <Button
                        size="small"
                        icon={<UserDeleteOutlined />}
                        loading={socialBusy === friend.username}
                        disabled={Boolean(socialBusy)}
                        onClick={() => handleRemoveFriend(friend.username)}
                      >
                        解除好友
                      </Button>
                    </div>
                  ))}
                </div>
              )}
            </div>

            <div className="social-block">
              <div className="social-block__head">
                <span className="social-block__title">可能认识的书友</span>
                <span className="social-block__count">{secondDegree.length}</span>
              </div>
              {secondDegree.length === 0 ? (
                <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无共同好友推荐" />
              ) : (
                <div className="social-list">
                  {secondDegree.map((person) => (
                    <div className="social-row" key={person.username}>
                      <div className="social-row__main">
                        <div className="social-row__name">{person.username}</div>
                        <div className="social-row__meta">
                          共同好友：{(person.mutualFriends || []).join("、") || "-"} · 已购 {person.purchasedCount} 本
                        </div>
                      </div>
                      <Button
                        size="small"
                        icon={<UserAddOutlined />}
                        loading={socialBusy === person.username}
                        disabled={Boolean(socialBusy)}
                        onClick={() => handleAddFriend(person.username)}
                      >
                        加为书友
                      </Button>
                    </div>
                  ))}
                </div>
              )}
            </div>
          </div>
        )}
      </section>
    </section>
  );
}

export function UserRoute() {
  const data = useLoaderData();
  const actionData = useActionData();
  const submit = useSubmit();

  return (
    <UserPage
      user={data.user}
      username={data.username}
      actionData={actionData}
      onLogout={() => {
        clearSavedScrollPositions();
        clearRecommendationCache();
        submit(null, { method: "post", action: "/logout" });
      }}
    />
  );
}

export default UserPage;
