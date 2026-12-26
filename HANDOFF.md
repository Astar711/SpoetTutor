# SportTutor 开发交接

更新于 2026-12-27 · Windows / PowerShell

**从这里接手**　V26 已归档。先读 [SPEC](./SPEC.md)、[TASKS](./TASKS.md) 末尾及[业务与技术差距核对](./docs/project/业务与技术差距核对.md)。后续按家庭与隐私、跨模块写入、前端与首页、后台作业与通知依次收尾。

**仓库与本地文件**　主分支为 `main`，远端为 [Astar711/SpoetTutor](https://github.com/Astar711/SpoetTutor)。先执行 `git status -sb`。请保留本地 `deploy/.secrets/` 及其配套数据卷。日志在 `logs/`，历史 ZIP 和校验值在 `artifacts/releases/`，旧实验原始数据在 `artifacts/验证记录/`。这些文件仅在原开发机保留。新克隆请先构建，按[开发指南](./docs/operations/本地开发与测试.md)启动。专题材料见[文档索引](./docs/README.md)。

## 业务和代码从哪里看

平台自营、多校区，教练由平台管理，家长可绑定多个孩子。跟一笔订单理解主链路最方便。家庭选课、教练和场地，预约并支付，平台发放或扣减权益，教练履约并记录成长，财务按履约结算。沿途还涉及优惠券、拼课、请假补课和退款。业务规则查[整体业务设计](./docs/business/整体业务设计.md)，实现与验收范围查[交付与验证](./docs/project/交付与验证.md)。

| 要改的部分 | 建议入口 |
| --- | --- |
| 页面与接口 | [首页](./frontend/src/pages/index/index.vue) → [API](./frontend/src/api.js) → [后端入口](./backend/sport-tutor-app/src/main/java/com/sporttutor/Api.java)。Vue 3 / uni-app 共用 H5、学员和教练小程序源码。[SportTutor.html](./docs/prototype/SportTutor.html) 是早期原型 |
| 订单与售后 | [OrderBoard](./frontend/src/pages/index/OrderBoard.vue) → [订单 HTTP 入口](./backend/sport-tutor-app/src/main/java/com/sporttutor/order) → [交易公开接口](./backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/api)。新旧写入口共用 CommandExecutor。其余跨表依赖见差距核对 |
| 预约与课表 | [BookingBoard](./frontend/src/pages/index/BookingBoard.vue) → [预约 HTTP 入口](./backend/sport-tutor-app/src/main/java/com/sporttutor/calendar) → [预约公开接口](./backend/sport-tutor-booking/src/main/java/com/sporttutor/booking/api)。交易占位和候补使用同一数据库事务 |
| 课时卡与权益 | [PassBoard](./frontend/src/pages/index/PassBoard.vue)、[PassSelector](./frontend/src/pages/index/PassSelector.vue) → [HTTP 入口](./backend/sport-tutor-app/src/main/java/com/sporttutor/passes) → [交易公开接口](./backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/api)。余额和流水由 PassLedger 管理，教学调用 PassRedemption |
| 教学履约与成长档案 | [TeachingBoard](./frontend/src/pages/index/TeachingBoard.vue) → [教学 HTTP 入口](./backend/sport-tutor-app/src/main/java/com/sporttutor/instruction) → [教学契约](./backend/sport-tutor-teaching/src/main/java/com/sporttutor/teaching/api)。批量出勤与核销同事务，上次测评按共享范围单独校验 |
| 财务与薪酬 | [FinanceBoard](./frontend/src/pages/index/FinanceBoard.vue) → [财务 HTTP 入口](./backend/sport-tutor-app/src/main/java/com/sporttutor/accounting) → [财务契约](./backend/sport-tutor-finance/src/main/java/com/sporttutor/finance/api)。自动记账和月结由教练行锁协调，原订单锁保护分次退费提成 |
| 其他写入与查询 | Java 21、Spring Boot 4.1.4、[八模块 Maven 单体](./backend/pom.xml)。从 app 的 Commands.java 看命令分派，从 Dashboard.java 看聚合查询。member 管账号与授权，resource 管资源，booking 管排课预约，trade 管交易，teaching 管教学 |
| 事务和异步 | common 的 Store.java、app 的 ops/Delivery.java 与 ops/Work.java。MySQL 8.4 为业务事实来源，主要用参数化 JDBC，校区用 MyBatis-Plus，另有 Redis 和 RabbitMQ。数据库变更追加 [Flyway 迁移](./backend/sport-tutor-app/src/main/resources/db/migration)，当前到 V26 |

## 本机恢复与验收

交接时开发服务 [8080 健康检查](http://127.0.0.1:8080/actuator/health) 返回 `UP`。新会话重新检查，已运行即可沿用。启动步骤、示例账号和环境依赖见 [README](./README.md)。需重建时先确认占用 JAR 的进程确属本项目，再停止对应实例。Windows 下运行中的 JAR 可能阻塞 clean。

| 场景 | 在仓库根目录执行 |
| --- | --- |
| 源码改动后构建 | `.\deploy\build.ps1` 执行 npm ci、三端构建和 Maven clean verify，H5 随 JAR 交付 |
| 开发服务未启动 | 确认 Docker Desktop 可用，运行 `.\deploy\start.ps1`，访问 [本地应用](http://127.0.0.1:8080/) |
| 隔离回归 | 单独终端运行 `.\deploy\start.ps1 -QA`，等 [18080 健康检查](http://127.0.0.1:18080/actuator/health) 返回 UP，再开终端运行 `.\deploy\test.ps1`。需 Chrome，仅使用合成数据 |

[V26 验收](./docs/verification/V26验证.md)通过 Java 37、客户端 19、HTTP 53、Chrome 19。三端编译成功，开发库迁移至 V26。升级前需停止旧版写入实例。

历史 [V20 验收](./docs/verification/V20验证.md)通过 Java 31、客户端 14、HTTP 47、Chrome 17。三端已编译。跨实例打卡、成长历史授权、整班中途失败回滚与缺勤用卡通过。当时已完成 V20 开发库迁移。独立实验使用 `.\deploy\test-teaching-scale.ps1`。

历史 [V19 验收](./docs/verification/V19验证.md)通过 Java 28、客户端 12、HTTP 46、浏览器 16。三端已编译，双实例课时竞争和课酬失败回滚通过。当时已完成 V19 开发库迁移。复跑万卡与故障实验使用 `.\deploy\test-pass-ledger.ps1`。

历史 [V18 验收](./docs/verification/V18验证.md)通过 23 项 Java、10 项客户端、42 组接口和 15 个浏览器用例。双实例改期、候补递补、维护竞争与消息、缓存恢复通过。十万课次实验为本地单客户端，不能用来推算生产吞吐。复跑使用 `.\deploy\test-booking-scale.ps1`，不要在开发终端直接加载实验辅助脚本 lab.ps1。

V17 [历史回归](./docs/verification/V17验证.md)通过 18 项 Java、8 项客户端、39 组接口和 14 个 Chrome 用例。双实例竞争、消息重放、依赖恢复与百万合成订单历史退款均通过。

V16.2 [历史回归记录](./docs/verification/V16.2验证.txt)为三端编译成功，14 个 Java、36 个接口、6 个前端单元、12 个 Chrome 用例通过。另做过双实例、消息重试去重、断连、还原、隐私和监控演练。小程序仅编译，支付为模拟，外部告警仅验证到回环接收器。真实微信、商户收款与对账、大模型、值班渠道和跨机容灾仍需外部条件及独立验收。

## 性能问题停在哪里

**区分交付版本和应用版本**　V16.1 优化通知投递、收件查询和数据库访问。V16.2 沿用 V16.1 的 JAR 和 V16 表结构，只调整本地开发与 QA 的 [Compose](./deploy/compose.yaml) 配置并补充诊断工具。InnoDB 后台 I/O 容量从 10000 / 20000 调为 200 / 400，redo 和 binlog 提交持久化均保持 1，生产模板未动。保留本地 `artifacts/releases/SportTutor-V16.1.zip`，分层复验脚本要从中提取同一应用。

同机分开跑两轮，每轮 15 分钟，120 个家庭，步间等待 350 ms，Hikari 池 12。两轮合计 563,692 次请求、140,923 单，计量期无请求错误、连接超时或账实差异。

| 指标 | 原配置 | 调整后 |
| --- | ---: | ---: |
| 整轮 P95 / P99（ms） | 74.7 / 194.5 | 65.1 / 136.3 |
| 最慢一分钟 P95（ms） | 244.1 | 142.6 |
| 平均等连接（ms） / 等待线程峰值 | 4.15 / 47 | 3.21 / 49 |
| 平均 COMMIT（ms） / 末次脏页数 | 3.05 / 1,511 | 3.61 / 3,834 |

**结论有边界**　34 个慢提交窗口全部伴随独立 Docker 卷同步变慢，其中 24 个也伴随 Windows 原生同步变慢。最有力的解释是共享存储路径排队，提交变慢后连接被占用更久。物理盘、驱动、WSL2 和 MySQL 内部调度各自的贡献未能独立量化。[历史单分钟 P95 超过 1 秒](./docs/operations/V16持续压测诊断与优化.md)在这两轮没有复现。均值改善，但等待峰值、提交耗时和脏页仍需跟踪。

若下一轮继续性能排查，优先分开统计启动期与稳态，延长同条件对照并观察脏页、检查点距离、停压后回落时间和连接排队持续时长。保留旧数据，另开输出目录。先读[分层分析](./docs/operations/V16.1分层压测与根因分析.md)、[离线时间线](./docs/verification/performance/io161/index.html)和[运维演练手册](./docs/operations/运维演练手册.md)。当前结果不能推算生产容量。

## 后续协作约定

用户兼顾真实上线和 Java 后端、AI 全栈求职。开发任务由助手主动实现、验证并讲清关键取舍，讨论任务按用户要求控制范围。聊天保留结论、风险和下一步。每轮向 TASKS 追加进展与验证依据，已定规范同步 SPEC，技术收获按需写入[学习笔记](./docs/learning/体育家教技术学习笔记.md#finance21a)和[模拟面试](./docs/learning/技术讨论与模拟面试.md#interview21)。学习材料以项目中的真实代码路径为引子，核心逻辑用少量伪代码，区分已实现、模拟验证和待接入。
