# SportTutor · 体育家教

SportTutor 是面向多校区体育培训机构的自营教学平台。家长为孩子选课和预约，教练签到、授课并记录成长，运营和财务人员处理排课、退款、对账与课酬结算。

[文档导航](./docs/README.md) · [本地开发与测试](./docs/operations/本地开发与测试.md) · [交付与验证](./docs/project/交付与验证.md) · [已知限制](./docs/project/业务与技术差距核对.md)

> **V26 已完成核心业务模块的第一轮重构。** [验收记录](./docs/verification/V26验证.md)覆盖资源启停、调价、优惠、授权和工单。支付仍使用模拟渠道，微信小程序完成编译，真机和生产环境尚未验收。请使用虚构数据。

## 体验一次私教预约

| 身份 | 本地账号 | 操作 |
| --- | --- | --- |
| 平台管理 | `admin` | 在排课页选择教练和场地，安排一节单次私教 |
| 学员家庭 | `parent` | 为孩子选课，核对费用，在订单页模拟支付 |
| 教练 | `coach` | 在课表中找到这节课，签到、完课并提交反馈 |
| 财务 | `finance` | 查看收款与课酬记录，核对订单、退款和结算 |

仅在 `local` 模式的空库中初始化示例账号，统一密码为 `Sprint2026!`。切换身份前请先退出登录。签到在开课前 15 分钟开放，开课后才能完课。若示例课次已过期，可由管理员重新排课。

## 从源码启动

准备 Windows、PowerShell 7.4+、JDK 21、Node.js 24、npm、Git 和 Docker Desktop 的 Linux 容器引擎。将用户级 `JAVA_HOME` 指向 JDK 21，首次构建和启动需要联网下载依赖与镜像。

```powershell
git clone https://github.com/Astar711/SpoetTutor.git SportTutor
Set-Location SportTutor
.\deploy\build.ps1
.\deploy\start.ps1
```

构建脚本生成 H5 和两个小程序，并把 H5 打进 Spring Boot JAR。启动脚本准备本地凭据、启动 MySQL、Redis 和 RabbitMQ，再启动应用。访问 [Web 应用](http://127.0.0.1:8080/) 或 [健康检查](http://127.0.0.1:8080/actuator/health)。

后续已有 JAR 时可直接运行 `.\deploy\start.ps1`。重新构建前先停止占用 JAR 的应用。请配套保管 `deploy/.secrets/` 和开发数据卷，避免丢失数据密钥。端口、停服、备份及小程序配置见[本地开发指南](./docs/operations/本地开发与测试.md)。

## 技术架构

| 目录 | 用途 |
| --- | --- |
| [backend/](./backend/pom.xml) | Java 21、Spring Boot 4.1.4、Spring Security、Maven 八模块单体。MySQL 8.4 存储业务数据，Flyway 管理迁移，使用 JDBC 和 MyBatis-Plus 访问数据 |
| [frontend/](./frontend/src) | Vue 3 + uni-app 共享源码，构建 H5、学员小程序和教练小程序 |
| [deploy/](./deploy) | Docker Compose、构建与启动脚本、隔离回归、监控和故障演练 |
| [docs/](./docs/README.md) | 业务设计、架构决策、版本验收、运维和学习材料 |

一次下单先由[交易模块](./backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/order/CheckoutService.java)报价。[订单接口](./docs/project/V17订单接口.md)收到确认金额后，经[事务执行器](./backend/sport-tutor-app/src/main/java/com/sporttutor/CommandExecutor.java)重新校验资源、价格和权益。核心写入在 MySQL 事务中完成，Redis 承载会话、热点缓存和限流。站内信通过[事务发件箱与 RabbitMQ](./backend/sport-tutor-app/src/main/java/com/sporttutor/ops/Delivery.java)异步投递。

## 验证与开发

完成构建后，在一个终端运行 `.\deploy\start.ps1 -QA`。等 [QA 健康检查](http://127.0.0.1:18080/actuator/health) 返回 `UP`，在另一个终端从仓库根目录运行 `.\deploy\test.ps1`。测试依赖 Chrome，使用独立的 QA 数据卷并写入合成数据。

[V21 财务与薪酬接口](./docs/project/V21财务与薪酬接口.md)和[财务验证](./docs/verification/V21验证.md)涵盖入账与月结竞争、跨期提成冲回、发放登记回滚和对账统计。

[V20 教学履约与成长档案](./docs/project/V20教学履约与成长档案接口.md)和[教学验证](./docs/verification/V20验证.md)说明整班事务、并发提交、历史成绩授权与故障回滚。

[V19 课时卡接口](./docs/project/V19课时卡与权益接口.md)和[一万张卡验证](./docs/verification/V19验证.md)说明权益扣减、部分退款、最后一次课竞争和核销失败回滚。

[V18 预约接口](./docs/project/V18预约与课表接口.md)和[十万课次验证](./docs/verification/V18验证.md)记录了课表权限、候补顺序、两实例改期与查询计划。

[V17 回归与百万订单实验](./docs/verification/V17验证.md)涵盖三端构建、接口与浏览器、双实例竞争、故障恢复和执行计划。历史持续压测见[分层压测报告](./docs/operations/V16.1分层压测与根因分析.md)。

开发前阅读[交接说明](./HANDOFF.md)、[工程规范](./SPEC.md)和[开发历程](./TASKS.md)。仓库保留源码、依赖锁文件和已整理的验收材料。运行日志、构建产物、未整理的采样、备份与历史 ZIP 仅保留在本机。
