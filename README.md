# SportTutor · 体育家教

SportTutor 是面向多校区体育培训机构的自营教学平台。家长为孩子选课和预约，教练签到、授课并记录成长，运营和财务人员处理排课、退款、对账与课酬结算。

**[v39.0.0](https://github.com/Astar711/SpoetTutor/tree/v39.0.0)** · [本地开发](./docs/operations/本地开发与测试.md) · [文档导航](./docs/README.md) · [交付范围](./docs/project/交付与验证.md) · [已知限制](./docs/project/业务与技术差距核对.md)

## V39 有哪些变化

| 主题 | 实现与验证 |
| --- | --- |
| [独立模拟支付](./docs/verification/V39独立模拟支付.md) | 独立 Java 进程和第二套 MySQL。通过断连、重复回调、扣款后重启、部分退款和关单冲回演练。双实例并发提交 16 次，8 笔订单各扣款、收款、发卡一次 |
| [JVM 与并发实验](./docs/verification/V38并发与JVM实验.md) | 固定 V37 业务代码，正反序完成十轮对照。9,600 次会话读取及 600 次抢课未显示虚拟线程的稳定吞吐优势，保留平台线程和 12 个数据库连接的基线 |
| [本地验收与升级](./docs/operations/V39升级与复验.md) | 152 项常规测试通过，另验证 V37 存量订单升级、独立渠道故障和双实例幂等。可从 [V37 归档](https://github.com/Astar711/SpoetTutor/tree/v37.0.0) 对照改动 |

默认本地流程使用同库模拟支付或线下复核。独立模拟服务只用于本机演练，不连接真实商户。微信真机、生产部署和生产容量仍需单独验证。

## 从源码启动

准备 Windows、PowerShell 7.4+、JDK 21、Node.js 24、npm、Git 和 Docker Desktop 的 Linux 容器引擎。将用户级 `JAVA_HOME` 指向 JDK 21，首次构建和启动需要联网下载依赖与镜像。

```powershell
git clone https://github.com/Astar711/SpoetTutor.git SportTutor
Set-Location SportTutor
.\deploy\build.ps1
.\deploy\start.ps1
```

构建脚本生成 H5 和两个小程序，并把 H5 打进 Spring Boot JAR。启动脚本准备本地凭据、启动 MySQL、Redis 和 RabbitMQ，再启动应用。访问 [Web 应用](http://127.0.0.1:8080/) 或 [健康检查](http://127.0.0.1:8080/actuator/health)。

默认克隆获取 `main`。复现本次归档时，在构建前运行 `git switch --detach v39.0.0`。后续已有同版本 JAR 时可直接运行 `.\deploy\start.ps1`。重新构建前先停止占用 JAR 的应用。请配套保管 `deploy/.secrets/` 和开发数据卷，避免丢失数据密钥。端口、停服、备份及小程序配置见[本地开发指南](./docs/operations/本地开发与测试.md)。

> **升级已有数据库**　当前主库对应 Flyway V39，共 32 个迁移。从 V37 升级新增一个迁移，从 V30 升级新增五个。独立模拟库单独初始化。先停写、备份并验证恢复，保留原数据密钥。升级后需要重新登录。步骤见[V39 升级与复验](./docs/operations/V39升级与复验.md)。

## 体验一次私教预约

| 身份 | 本地账号 | 操作 |
| --- | --- | --- |
| 平台管理 | `admin` | 在排课页选择教练和场地，安排一节单次私教 |
| 学员家庭 | `parent` | 为孩子选课，核对费用，在订单页模拟支付 |
| 教练 | `coach` | 在课表中找到这节课，签到、完课并提交反馈 |
| 财务 | `finance` | 查看收款与课酬记录，核对订单、退款和结算 |

仅在 `local` 模式的空库中初始化示例账号，统一密码为 `Sprint2026!`。切换身份前请先退出登录。签到在开课前 15 分钟开放，开课后才能完课。若示例课次已过期，可由管理员重新排课。

**体验独立支付**　构建完成后，在单独的 PowerShell 窗口运行 `.\deploy\test-payment.ps1 -Interactive`，访问 [18086 临时环境](http://127.0.0.1:18086/)。选择「独立渠道模拟支付」后刷新订单查看确认结果。按回车会结束演练并清理临时数据。

## 技术架构

| 目录 | 用途 |
| --- | --- |
| [backend/](./backend/pom.xml) | Java 21、Spring Boot 4.1.4、Spring Security、主应用为八模块单体。MySQL 8.4 存储业务数据，Flyway 管理迁移，使用 JDBC 和 MyBatis-Plus 访问数据 |
| [payment-wire](./backend/payment-wire) 与 [payment-simulator](./backend/payment-simulator) | 前者定义签名协议与流水格式，后者独立打包并维护模拟账本 |
| [frontend/](./frontend/src) | Vue 3 + uni-app 共享源码，构建 H5、学员小程序和教练小程序 |
| [deploy/](./deploy) | Docker Compose、构建与启动脚本、隔离回归、监控和故障演练 |
| [docs/](./docs/README.md) | 业务设计、架构决策、版本验收、运维和学习材料 |

一次下单先由[交易模块](./backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/order/CheckoutService.java)报价。[订单接口](./docs/project/V17订单接口.md)收到确认金额后，经[事务执行器](./backend/sport-tutor-app/src/main/java/com/sporttutor/CommandExecutor.java)重新校验资源、价格和权益。核心写入在 MySQL 事务中完成，Redis 承载会话、热点缓存和限流。站内信通过[事务发件箱与 RabbitMQ](./backend/sport-tutor-app/src/main/java/com/sporttutor/ops/Delivery.java)异步投递。

## 复现验证

在构建完成的目录中运行下列脚本。各项实验应分开执行，均使用独立的临时 Docker 环境。运行前先停用占用对应端口的 QA 服务。

| 命令 | 检查内容 |
| --- | --- |
| [`.\deploy\test-jvm.ps1`](./deploy/test-jvm.ps1) | 十轮带 JFR 的对照实验。需完整 JDK 21，应用端口 18085 |
| [`.\deploy\test-payment.ps1 -WithPeer`](./deploy/test-payment.ps1) | 用独立渠道核对重复通知、超时、进程重启、部分退款和单边账。业务端口 18086、18087，模拟渠道 19091 |
| [`.\deploy\test-release.ps1`](./deploy/test-release.ps1) | 依赖 Chrome。验证空库迁移、客户端、HTTP、浏览器、隔离恢复和应用重启。应用端口为 18080 |
| [`.\deploy\test-database-audit.ps1`](./deploy/test-database-audit.ps1) | 使用 1,000 和 50,000 条合成订单采样，记录分位数、查询计划和异常核对结果。应用端口为 18086 |

[数据库与性能审查](./docs/verification/V30数据库与性能专项审查.md)和[V37 复验](./docs/verification/V31至V37验证.md)保留了优化前后的样本。双向对账增加了查漏范围和耗时，财务首页改为按需核对。页面显示「待核对」时尚未执行完整检查。

## 开发与交接

从[工程规范](./SPEC.md)、[开发历程](./TASKS.md)和[交接说明](./HANDOFF.md)了解当前约束。各模块的业务设计、接口、实验记录、[学习笔记](./docs/learning/体育家教技术学习笔记.md#module38)与[模拟面试](./docs/learning/技术讨论与模拟面试.md#interview38)集中在[文档导航](./docs/README.md)。

[持续集成](./.github/workflows/verify.yml)在分支推送和拉取请求时执行验证。发布镜像需要在主分支手动选择。Git 仓库保留源码、迁移、锁文件及整理后的验证证据。[JVM 毫秒样本和汇总](./docs/verification/performance/jvm38/)可离线复算。本机凭据、数据卷、日志、原始 JFR、备份和构建产物不随 Git 分发。
