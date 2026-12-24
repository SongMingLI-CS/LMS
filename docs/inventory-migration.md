# 馆藏并发保护与升级

V7 面向 MySQL 8.0.16 及以上。书目和流通记录各有一个由 JPA 维护的版本列。库存须满足 0 ≤ 可借 ≤ 总量。并发写入冲突返回 HTTP 409，界面应刷新后再让馆员决定要不要重试。请勿重放未确认结果的写操作。

## 接入已有馆藏

1. 停止旧应用及定时写入，备份并在隔离环境验证可恢复。请勿将新旧应用混用，旧进程不会推进版本列。
2. 核实 Flyway 历史与实际表结构。新空库从 V1 开始，历史完整的库正常升级。遇到非空且没有历史的库会停止启动。比对完整结构后由维护人决定应基线到哪个版本，不要直接开启自动基线。
3. 先执行只读检查。第一条必须为零。第二条的结果要与馆员逐项对账，待取和在借各占一份，排队不占份额。禁止直接猜测覆盖历史库存。

~~~sql
SELECT COUNT(*) AS invalid_rows
FROM books WHERE stock < 0 OR available < 0 OR available > stock;

SELECT b.id, b.stock, b.available, COUNT(r.id) AS occupied
FROM books b LEFT JOIN borrow_records r
  ON r.book_id = b.id AND r.status IN ('borrowed','awaiting_pickup')
GROUP BY b.id, b.stock, b.available
HAVING b.stock - b.available <> COUNT(r.id);
~~~

4. 在备份副本先运行迁移，确认两个 version 列、chk_books_inventory 约束和 Flyway 记录。已有本地 V7 要先比对校验和，不能重复手工执行。MySQL DDL 有隐式提交，遇到部分变更应停止写入并从已验证的快照恢复；不要跳过失败历史。
5. 应用回退时停止所有写入，先保全升级后产生的业务记录，再用与数据库快照匹配的应用启动。不要在活动库直接删列或清空历史。

## 复现

使用全新的本机临时 MySQL，在回环地址和独立端口创建 lms_it_ 加小写随机后缀的空库。将 SPRING_DATASOURCE_URL 指到这个库，显式配置临时 DB_USERNAME、DB_PASSWORD、JWT_SECRET、MAIL_USERNAME 和 MAIL_PASSWORD，禁用外发邮件。设 LMS_MYSQL_IT=true、SPRING_JPA_HIBERNATE_DDL_AUTO=validate 后执行以下命令。单独执行默认 test 不会选中 IT 类。

~~~sh
mvn -B -Dfrontend.skip=true "-Dtest=InventoryIntegrityIT,ConcurrencyResponseTest" test
~~~

检查实际执行数和跳过数。没有显式启用或地址不匹配时集成类会跳过，不能当作通过。
