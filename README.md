# SportTutor · 体育家教

SportTutor 是面向多校区体育培训机构的自营教学平台。家长为孩子选课和预约，教练签到、授课并记录成长，运营和财务人员处理排课、退款、对账与课酬结算。

**[v40.0.0](https://github.com/Astar711/SpoetTutor/tree/v40.0.0)** · [本地开发](./docs/operations/本地开发与测试.md) · [升级与复验](./docs/operations/V40升级与复验.md) · [文档导航](./docs/README.md) · [交付范围](./docs/project/交付与验证.md) · [已知限制](./docs/project/业务与技术差距核对.md)

## V40 架构治理

本版保留模块化单体，把三条容易出错的业务规则写进接口契约、架构图和回归测试。先看 [ADD 架构图谱](./docs/architecture/ADD架构图谱.md)，再按下表追到源码和实验。

| 场景 | 本版改动 | 验证依据 |
| --- | --- | --- |
| 架构演进 | 17 张机制与业务图关联源码。核对 Maven 声明、编译依赖与订单状态机 | [复杂度审查](./docs/architecture/V40架构与复杂度审查.md) · [图谱维护](./.arch/README.md) |
| 订单支付 | 交易模块统一渠道状态计算。保留 `channel_state`，新客户端用 `channelState` 展示 | [接口兼容](./docs/project/V17订单接口.md#channel-read) · [查询对照](./docs/verification/V40订单渠道投影.md) |
| 教学影像 | 教学模块统一写入，删图或撤销授权后，已通过预检的旧上传无法覆盖新状态 | [读写约定](./docs/project/V20教学履约与成长档案接口.md#photo) · [并发与换钥](./docs/verification/V40教学影像治理.md) |
| 预约调课 | 调整预约与订单的加锁顺序，锁后复核名单和时间。保留旧请求格式 | [改期契约](./docs/project/V18预约与课表接口.md#change) · [双实例死锁对照](./docs/verification/V40预约锁治理.md) |

本地 164 项常规测试通过。双实例实验在旧版本复现了课次与订单的循环等待，新版本在相同时序下未再触发。整节调课的 HTTP P95 在 50 人班从 339.89 ms 降到 94.42 ms，单人班增加 9.70 ms。详见[实验条件及 1,200 条样本](./docs/verification/V40预约锁治理.md)。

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

默认克隆获取 `main`。复现本次归档时，在构建前运行 `git switch --detach v40.0.0`。后续已有同版本 JAR 时可直接运行 `.\deploy\start.ps1`。重新构建前先停止占用 JAR 的应用。请配套保管 `deploy/.secrets/` 和开发数据卷，避免丢失数据密钥。端口、停服、备份及小程序配置见[本地开发指南](./docs/operations/本地开发与测试.md)。

> **升级已有数据库**　V40 主库共 33 个 Flyway 迁移。从 V39 升级只新增 `teaching_record.photo_revision`。请先停止所有旧写入实例，备份数据库和配套密钥，验证恢复后再升级。严禁新旧写入实例混跑。其他起点和回退步骤见 [V40 升级与复验](./docs/operations/V40升级与复验.md)。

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
| [.arch/](./.arch/README.md) | Mermaid 源图，由 [架构工具](./deploy/architecture) 生成阅读页并校验关键约束 |
| [backend/](./backend/pom.xml) | Java 21、Spring Boot 4.1.4、Spring Security、主应用为八模块单体。MySQL 8.4 存储业务数据，Flyway 管理迁移，使用 JDBC 和 MyBatis-Plus 访问数据 |
| [payment-wire](./backend/payment-wire) 与 [payment-simulator](./backend/payment-simulator) | 前者定义签名协议与流水格式，后者独立打包并维护模拟账本 |
| [frontend/](./frontend/src) | Vue 3 + uni-app 共享源码，构建 H5、学员小程序和教练小程序 |
| [deploy/](./deploy) | Docker Compose、构建与启动脚本、隔离回归、监控和故障演练 |
| [docs/](./docs/README.md) | 业务设计、架构决策、版本验收、运维和学习材料 |

一次下单先由[交易模块](./backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/order/CheckoutService.java)报价。[订单接口](./docs/project/V17订单接口.md)收到确认金额后，经[事务执行器](./backend/sport-tutor-app/src/main/java/com/sporttutor/CommandExecutor.java)重新校验资源、价格和权益。核心写入在 MySQL 事务中完成，Redis 承载会话、热点缓存和限流。站内信通过[事务发件箱与 RabbitMQ](./backend/sport-tutor-app/src/main/java/com/sporttutor/ops/Delivery.java)异步投递。

## 复现验证

构建后使用 Python 3.9+ 运行 `python deploy/architecture/model.py --compiled` 检查图谱与编译产物。以下脚本从仓库根目录运行。各项实验应分开执行，均使用独立的临时 Docker 环境。运行前先停用占用对应端口的 QA 服务。

| 命令 | 检查内容 |
| --- | --- |
| [`.\deploy\test-booking-locks.ps1`](./deploy/test-booking-locks.ps1) | 两个应用实例并发验证调课、改期、退款与故障回滚，端口 18085、18086 |
| [`.\deploy\test-media.ps1`](./deploy/test-media.ps1) | 影像上传竞争、删除、授权变更与密钥轮换，应用端口 18085 |
| [`.\deploy\test-jvm.ps1`](./deploy/test-jvm.ps1) | 十轮带 JFR 的对照实验。需完整 JDK 21，应用端口 18085 |
| [`.\deploy\test-payment.ps1 -WithPeer`](./deploy/test-payment.ps1) | 用独立渠道核对重复通知、超时、进程重启、部分退款和单边账。业务端口 18086、18087，模拟渠道 19091 |
| [`.\deploy\test-release.ps1`](./deploy/test-release.ps1) | 依赖 Chrome。验证空库迁移、客户端、HTTP、浏览器、隔离恢复和应用重启。应用端口为 18080 |
| [`.\deploy\test-database-audit.ps1`](./deploy/test-database-audit.ps1) | 使用 1,000 和 50,000 条合成订单采样，记录分位数、查询计划和异常核对结果。应用端口为 18086 |

上一版 [v39.0.0](https://github.com/Astar711/SpoetTutor/tree/v39.0.0) 收录了 [JVM 对照实验](./docs/verification/V38并发与JVM实验.md)和[独立模拟支付](./docs/verification/V39独立模拟支付.md)。[数据库与性能审查](./docs/verification/V30数据库与性能专项审查.md)和[V37 复验](./docs/verification/V31至V37验证.md)保留了优化前后的样本。双向对账增加了查漏范围和耗时，财务首页改为按需核对。页面显示「待核对」时尚未执行完整检查。

## 开发与交接

从[工程规范](./SPEC.md)、[开发历程](./TASKS.md)和[交接说明](./HANDOFF.md)了解当前约束。各模块的业务设计、接口、实验记录、[学习笔记](./docs/learning/体育家教技术学习笔记.md#module40)与[模拟面试](./docs/learning/技术讨论与模拟面试.md#interview40)集中在[文档导航](./docs/README.md)。

[持续集成](./.github/workflows/verify.yml)在分支推送和拉取请求时执行验证。发布镜像需要在主分支手动选择。Git 仓库保留源码、迁移、锁文件及整理后的验证证据。[JVM 毫秒样本和汇总](./docs/verification/performance/jvm38/)可离线复算。本机凭据、数据卷、日志、原始 JFR、备份和构建产物不随 Git 分发。
