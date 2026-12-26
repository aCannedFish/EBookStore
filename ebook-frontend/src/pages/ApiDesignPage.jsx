import { Typography } from "antd";
import ApiSpecPanel from "../components/ApiSpecPanel";
import { requireAdminSnapshot } from "../routes/authRouteHandlers";

export function apiDesignLoader() {
  requireAdminSnapshot();
  return null;
}

export { ApiSpecPanel as ApiDesignPanel };

export default function ApiDesignPage() {
  return (
    <section className="page card" aria-label="接口规约">
      <header className="page__header">
        <Typography.Title level={3} className="page__title">
          接口规约
        </Typography.Title>
      </header>
      <div className="page__section">
        <ApiSpecPanel />
      </div>
    </section>
  );
}
