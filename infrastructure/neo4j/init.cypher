// Neo4j 图谱初始化脚本：定义唯一性约束并使用 MERGE 录入无重复测试数据

// 1. 唯一性约束：确保 User.username 与 Book.bookId 全局唯一
CREATE CONSTRAINT user_username_unique IF NOT EXISTS
FOR (u:User) REQUIRE u.username IS UNIQUE;

CREATE CONSTRAINT book_bookId_unique IF NOT EXISTS
FOR (b:Book) REQUIRE b.bookId IS UNIQUE;

// 清理旧版具名示例节点与 DefaultUser，避免持久化卷中产生重复统计
MATCH (u:User)
WHERE u.username IN ['DefaultUser', 'alice', 'bob', 'carol', 'dave', 'eve']
DETACH DELETE u;

// 2. 初始化用户节点（均对应 MySQL users 表中的真实账号：admin 及 用户A～用户F）
MERGE (uAdmin:User {username: 'admin'})
  SET uAdmin.displayName = '系统管理员'
MERGE (uA:User {username: '用户A'})
  SET uA.displayName = '用户A'
MERGE (uB:User {username: '用户B'})
  SET uB.displayName = '用户B'
MERGE (uC:User {username: '用户C'})
  SET uC.displayName = '用户C'
MERGE (uD:User {username: '用户D'})
  SET uD.displayName = '用户D'
MERGE (uE:User {username: '用户E'})
  SET uE.displayName = '用户E'
MERGE (uF:User {username: '用户F'})
  SET uF.displayName = '用户F'

// 3. 初始化图书节点（bookId 与 title 对应书城 MySQL books 表）
MERGE (b1:Book {bookId: 1})
  SET b1.title = 'Digital Fundamentals'
MERGE (b2:Book {bookId: 2})
  SET b2.title = 'Fundamentals of Computer Graphics'
MERGE (b4:Book {bookId: 4})
  SET b4.title = 'Introduction To Algorithms'
MERGE (b9:Book {bookId: 9})
  SET b9.title = '微服务架构设计模式'
MERGE (b10:Book {bookId: 10})
  SET b10.title = '微服务设计'
MERGE (b13:Book {bookId: 13})
  SET b13.title = 'Structure and Interpretation of Computer Programs'
MERGE (b17:Book {bookId: 17})
  SET b17.title = 'Refactoring: Improving the Design of Existing Code'
MERGE (b18:Book {bookId: 18})
  SET b18.title = 'Design Patterns: Elements of Reusable Object-Oriented Software'
MERGE (b21:Book {bookId: 21})
  SET b21.title = 'Modern Operating Systems'
MERGE (b35:Book {bookId: 35})
  SET b35.title = 'Designing Data-Intensive Applications'
MERGE (b36:Book {bookId: 36})
  SET b36.title = 'Deep Learning'
MERGE (b43:Book {bookId: 43})
  SET b43.title = 'Reinforcement Learning: An Introduction'
MERGE (b53:Book {bookId: 53})
  SET b53.title = '深入理解计算机系统（原书第3版）'
MERGE (b98:Book {bookId: 98})
  SET b98.title = '离散数学及其应用（原书第8版）'

// 4. 构建好友关系（1度、2度与3度对照网络）
// 用户A 的 1 度好友：用户B, 用户C
MERGE (uA)-[:FRIEND_OF]->(uB)
MERGE (uA)-[:FRIEND_OF]->(uC)
// 用户B 的好友：用户D, admin（相对于 用户A 为 2 度好友）
MERGE (uB)-[:FRIEND_OF]->(uD)
MERGE (uB)-[:FRIEND_OF]->(uAdmin)
// 用户C 的好友：用户D, 用户E（相对于 用户A 为 2 度好友）
MERGE (uC)-[:FRIEND_OF]->(uD)
MERGE (uC)-[:FRIEND_OF]->(uE)
// 用户E 的好友：用户F（相对于 用户A 为 3 度好友，用于验证 *1..2 跳数边界）
MERGE (uE)-[:FRIEND_OF]->(uF)

// 5. 构建购书关系（PURCHASED，与 MySQL 订单数据保持一致）
// 用户A 已购图书（查询推荐时通过 WHERE NOT 过滤）
MERGE (uA)-[:PURCHASED]->(b1)
MERGE (uA)-[:PURCHASED]->(b2)
MERGE (uA)-[:PURCHASED]->(b4)

// admin 已购图书
MERGE (uAdmin)-[:PURCHASED]->(b1)
MERGE (uAdmin)-[:PURCHASED]->(b53)

// 1 度好友购书记录
MERGE (uB)-[:PURCHASED]->(b1)
MERGE (uB)-[:PURCHASED]->(b35)
MERGE (uB)-[:PURCHASED]->(b18)
MERGE (uB)-[:PURCHASED]->(b9)

MERGE (uC)-[:PURCHASED]->(b4)
MERGE (uC)-[:PURCHASED]->(b35)
MERGE (uC)-[:PURCHASED]->(b18)
MERGE (uC)-[:PURCHASED]->(b17)
MERGE (uC)-[:PURCHASED]->(b10)

// 2 度好友购书记录（#18 形成 4→3→2→1 梯度；#21 演示 2人/2度 与 #17 2人/1度 排序）
MERGE (uD)-[:PURCHASED]->(b35)
MERGE (uD)-[:PURCHASED]->(b18)
MERGE (uD)-[:PURCHASED]->(b21)
MERGE (uD)-[:PURCHASED]->(b13)

MERGE (uE)-[:PURCHASED]->(b35)
MERGE (uE)-[:PURCHASED]->(b17)
MERGE (uE)-[:PURCHASED]->(b21)
MERGE (uE)-[:PURCHASED]->(b98)

// 3 度好友 用户F 独有购书记录（验证 *1..2 边界：不进入 用户A 推荐，进入 用户C/E 推荐）
MERGE (uF)-[:PURCHASED]->(b36)
MERGE (uF)-[:PURCHASED]->(b43);
