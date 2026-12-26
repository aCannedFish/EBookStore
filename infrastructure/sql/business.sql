-- 升级旧版演示账号并确保用户A～用户F均存在真实数据库账号。
USE ebook_backend;
UPDATE users
SET username = '用户A', password = 'A123456', email = 'user-a@example.com'
WHERE username = 'DefaultUser'
  AND NOT EXISTS (SELECT 1 FROM (SELECT username FROM users) AS existing_users WHERE existing_users.username = '用户A');
INSERT IGNORE INTO users (username, password, email, signature, level, enabled) VALUES
('用户A', 'A123456', 'user-a@example.com', '愿你在书页间，遇见更好的自己。', '普通用户', TRUE),
('用户B', 'B123456', 'user-b@example.com', '偏爱分布式系统与架构设计。', '普通用户', TRUE),
('用户C', 'C123456', 'user-c@example.com', '专注代码重构与微服务实践。', '普通用户', TRUE),
('用户D', 'D123456', 'user-d@example.com', '喜欢计算机经典教材与算法。', '普通用户', TRUE),
('用户E', 'E123456', 'user-e@example.com', '关注操作系统与底层原理。', '普通用户', TRUE),
('用户F', 'F123456', 'user-f@example.com', '深度学习与人工智能爱好者。', '普通用户', TRUE);

-- 库存沿用书城的 ebook_backend.books。订单中心使用独立 Database。
CREATE DATABASE IF NOT EXISTS ebook_orders CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE ebook_orders;
CREATE TABLE IF NOT EXISTS orders (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    order_no VARCHAR(64) NOT NULL UNIQUE,
    request_id VARCHAR(64) NOT NULL UNIQUE,
    user_id BIGINT NOT NULL,
    username_snapshot VARCHAR(60) NOT NULL,
    items_snapshot JSON NOT NULL,
    total_price INT NOT NULL,
    status VARCHAR(20) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_orders_user_created (user_id, created_at),
    CHECK (total_price >= 0)
);
CREATE TABLE IF NOT EXISTS order_items (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    order_id BIGINT NOT NULL,
    book_id BIGINT NOT NULL,
    title_snapshot VARCHAR(150) NOT NULL,
    isbn_snapshot VARCHAR(30) NOT NULL,
    qty INT NOT NULL,
    unit_price INT NOT NULL,
    UNIQUE KEY uk_order_book (order_id, book_id),
    CONSTRAINT fk_center_order FOREIGN KEY (order_id) REFERENCES orders(id),
    CHECK (qty > 0 AND unit_price >= 0)
);
-- 迁移已有订单。再次启动只补充未迁移的订单，不覆盖新订单库中的付款状态。
INSERT IGNORE INTO orders (order_no, request_id, user_id, username_snapshot, items_snapshot, total_price, status, created_at)
SELECT o.order_no, CONCAT('legacy-', o.id), o.user_id, u.username,
       JSON_ARRAYAGG(JSON_OBJECT('bookId', b.id, 'title', b.title, 'isbn', b.isbn,
           'qty', i.qty, 'unitPrice', i.unit_price)),
       SUM(i.qty * i.unit_price), o.status, o.created_at
FROM ebook_backend.orders o
JOIN ebook_backend.users u ON u.id = o.user_id
JOIN ebook_backend.order_items i ON i.order_id = o.id
JOIN ebook_backend.books b ON b.id = i.book_id
GROUP BY o.id, o.order_no, o.user_id, u.username, o.status, o.created_at;
UPDATE orders SET username_snapshot = '用户A' WHERE username_snapshot = 'DefaultUser';
-- 通过 legacy 请求编号关联迁入的订单主键，明细行沿用原订单成交价。
INSERT IGNORE INTO order_items (order_id, book_id, title_snapshot, isbn_snapshot, qty, unit_price)
SELECT target.id, i.book_id, b.title, b.isbn, i.qty, i.unit_price
FROM ebook_backend.order_items i
JOIN ebook_backend.orders old_order ON old_order.id = i.order_id
JOIN orders target ON target.request_id = CONCAT('legacy-', old_order.id)
JOIN ebook_backend.books b ON b.id = i.book_id;

-- 为图谱中的已购关系写入真实订单记录（按 ISBN 关联，幂等 INSERT IGNORE，避免重复插入）。
-- 推荐效果设计（以 用户A 视角）：
--   4 人购买（1度可达）：#35 Designing Data-Intensive Applications
--   3 人购买（1度可达）：#18 Design Patterns（用户B、用户C、用户D）
--   2 人购买（1度可达）：#17 Refactoring（用户C、用户E）
--   2 人购买（2度可达）：#21 Modern Operating Systems（用户D、用户E）→ 与 #17 对比演示 minDegree 排序
--   1 人购买（1度可达）：#9 微服务架构设计模式（用户B）、#10 微服务设计（用户C）
--   1 人购买（2度可达）：#13 SICP（用户D）、#53 CSAPP（admin）、#98 离散数学及其应用（用户E，跨分类）
--   3 度好友 用户F 独占（不进入 用户A 推荐，但进入 用户C 2度 / 用户E 1度推荐）：#36 Deep Learning、#43 Reinforcement Learning
INSERT IGNORE INTO orders (order_no, request_id, user_id, username_snapshot, items_snapshot, total_price, status)
SELECT 'ORD-GRAPH-ADMIN', 'seed-graph-admin', u.id, u.username,
       JSON_ARRAYAGG(JSON_OBJECT('bookId', b.id, 'title', b.title, 'isbn', b.isbn, 'qty', 1, 'unitPrice', b.price)),
       SUM(b.price), 'paid'
FROM ebook_backend.users u
JOIN ebook_backend.books b ON b.isbn IN ('978-0-00-000000-1', '9787111544937')
WHERE u.username = 'admin'
GROUP BY u.id, u.username;
INSERT IGNORE INTO order_items (order_id, book_id, title_snapshot, isbn_snapshot, qty, unit_price)
SELECT o.id, b.id, b.title, b.isbn, 1, b.price
FROM orders o JOIN ebook_backend.books b ON b.isbn IN ('978-0-00-000000-1', '9787111544937')
WHERE o.request_id = 'seed-graph-admin';

INSERT IGNORE INTO orders (order_no, request_id, user_id, username_snapshot, items_snapshot, total_price, status)
SELECT 'ORD-GRAPH-USER-B', 'seed-graph-user-b', u.id, u.username,
       JSON_ARRAYAGG(JSON_OBJECT('bookId', b.id, 'title', b.title, 'isbn', b.isbn, 'qty', 1, 'unitPrice', b.price)),
       SUM(b.price), 'paid'
FROM ebook_backend.users u
JOIN ebook_backend.books b ON b.isbn IN ('978-0-00-000000-1', '9787111600001', '9780201633610', '9781449373320')
WHERE u.username = '用户B'
GROUP BY u.id, u.username;
INSERT IGNORE INTO order_items (order_id, book_id, title_snapshot, isbn_snapshot, qty, unit_price)
SELECT o.id, b.id, b.title, b.isbn, 1, b.price
FROM orders o JOIN ebook_backend.books b ON b.isbn IN ('978-0-00-000000-1', '9787111600001', '9780201633610', '9781449373320')
WHERE o.request_id = 'seed-graph-user-b';

INSERT IGNORE INTO orders (order_no, request_id, user_id, username_snapshot, items_snapshot, total_price, status)
SELECT 'ORD-GRAPH-USER-C', 'seed-graph-user-c', u.id, u.username,
       JSON_ARRAYAGG(JSON_OBJECT('bookId', b.id, 'title', b.title, 'isbn', b.isbn, 'qty', 1, 'unitPrice', b.price)),
       SUM(b.price), 'paid'
FROM ebook_backend.users u
JOIN ebook_backend.books b ON b.isbn IN ('978-3-00-000000-4', '9787115400002', '9780134757599', '9780201633610', '9781449373320')
WHERE u.username = '用户C'
GROUP BY u.id, u.username;
INSERT IGNORE INTO order_items (order_id, book_id, title_snapshot, isbn_snapshot, qty, unit_price)
SELECT o.id, b.id, b.title, b.isbn, 1, b.price
FROM orders o JOIN ebook_backend.books b ON b.isbn IN ('978-3-00-000000-4', '9787115400002', '9780134757599', '9780201633610', '9781449373320')
WHERE o.request_id = 'seed-graph-user-c';

INSERT IGNORE INTO orders (order_no, request_id, user_id, username_snapshot, items_snapshot, total_price, status)
SELECT 'ORD-GRAPH-USER-D', 'seed-graph-user-d', u.id, u.username,
       JSON_ARRAYAGG(JSON_OBJECT('bookId', b.id, 'title', b.title, 'isbn', b.isbn, 'qty', 1, 'unitPrice', b.price)),
       SUM(b.price), 'paid'
FROM ebook_backend.users u
JOIN ebook_backend.books b ON b.isbn IN ('9780262510875', '9780201633610', '9780133591620', '9781449373320')
WHERE u.username = '用户D'
GROUP BY u.id, u.username;
INSERT IGNORE INTO order_items (order_id, book_id, title_snapshot, isbn_snapshot, qty, unit_price)
SELECT o.id, b.id, b.title, b.isbn, 1, b.price
FROM orders o JOIN ebook_backend.books b ON b.isbn IN ('9780262510875', '9780201633610', '9780133591620', '9781449373320')
WHERE o.request_id = 'seed-graph-user-d';

INSERT IGNORE INTO orders (order_no, request_id, user_id, username_snapshot, items_snapshot, total_price, status)
SELECT 'ORD-GRAPH-USER-E', 'seed-graph-user-e', u.id, u.username,
       JSON_ARRAYAGG(JSON_OBJECT('bookId', b.id, 'title', b.title, 'isbn', b.isbn, 'qty', 1, 'unitPrice', b.price)),
       SUM(b.price), 'paid'
FROM ebook_backend.users u
JOIN ebook_backend.books b ON b.isbn IN ('9780134757599', '9780133591620', '9781449373320', '9787111636878')
WHERE u.username = '用户E'
GROUP BY u.id, u.username;
INSERT IGNORE INTO order_items (order_id, book_id, title_snapshot, isbn_snapshot, qty, unit_price)
SELECT o.id, b.id, b.title, b.isbn, 1, b.price
FROM orders o JOIN ebook_backend.books b ON b.isbn IN ('9780134757599', '9780133591620', '9781449373320', '9787111636878')
WHERE o.request_id = 'seed-graph-user-e';

INSERT IGNORE INTO orders (order_no, request_id, user_id, username_snapshot, items_snapshot, total_price, status)
SELECT 'ORD-GRAPH-USER-F', 'seed-graph-user-f', u.id, u.username,
       JSON_ARRAYAGG(JSON_OBJECT('bookId', b.id, 'title', b.title, 'isbn', b.isbn, 'qty', 1, 'unitPrice', b.price)),
       SUM(b.price), 'paid'
FROM ebook_backend.users u
JOIN ebook_backend.books b ON b.isbn IN ('9780262035613', '9780262039246')
WHERE u.username = '用户F'
GROUP BY u.id, u.username;
INSERT IGNORE INTO order_items (order_id, book_id, title_snapshot, isbn_snapshot, qty, unit_price)
SELECT o.id, b.id, b.title, b.isbn, 1, b.price
FROM orders o JOIN ebook_backend.books b ON b.isbn IN ('9780262035613', '9780262039246')
WHERE o.request_id = 'seed-graph-user-f';

USE ebook_backend;
-- 库存参与方每个请求保存一条预留；补偿时读取 items_json 中原先扣减的数量。
CREATE TABLE IF NOT EXISTS stock_reservations (
    request_id VARCHAR(64) PRIMARY KEY,
    status VARCHAR(20) NOT NULL,
    items_json JSON NOT NULL,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
);
-- 队列状态独立于付款状态。SSE 订阅和刷新均读取这张表中的处理结果。
CREATE TABLE IF NOT EXISTS order_jobs (
    id VARCHAR(64) PRIMARY KEY,
    user_id BIGINT NOT NULL,
    status VARCHAR(20) NOT NULL,
    command_json JSON NOT NULL,
    result_json JSON,
    message VARCHAR(500),
    created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    INDEX idx_jobs_user_created (user_id, created_at)
);
