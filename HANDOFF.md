# SportTutor 开发交接

更新于 2026-12-29 · Windows / PowerShell

**当前归档**　[v40.0.0](https://github.com/Astar711/SpoetTutor/tree/v40.0.0) 包含 ADD 图谱、订单渠道投影、教学影像治理和预约锁治理。接手时先读 [SPEC](./SPEC.md)、[TASKS](./TASKS.md) 末尾和[差距核对](./docs/project/业务与技术差距核对.md)。[文档索引](./docs/README.md)按版本关联接口、验证记录、学习笔记和模拟面试。

**升级前**　主库 33 个迁移，最高 V40。独立模拟库仍为 V1。从 [v39.0.0](https://github.com/Astar711/SpoetTutor/tree/v39.0.0) 升级仅增加照片版本列。先停止旧写入者，保留原密钥并验证备份能恢复。详细步骤和验收口径见 [V40 升级与复验](./docs/operations/V40升级与复验.md)。本轮验收使用隔离卷，未对开发库执行升级。真实支付、微信真机和生产环境需另行验收。

**改动前**　从 [ADD 图谱](./docs/architecture/ADD架构图谱.md) 找到对应机制和源码。区分编译依赖、运行时调用和跨表加锁。改动对应的 [Mermaid 源图](./.arch/README.md) 后再生成阅读页。渠道状态保留新旧字段，影像写入按授权与照片版本复核，调课冲突需刷新后重新确认。剩余问题见[复杂度审查](./docs/architecture/V40架构与复杂度审查.md)。

**仓库与本地文件**　主分支为 `main`，远端为 [Astar711/SpoetTutor](https://github.com/Astar711/SpoetTutor)。先执行 `git status -sb`。保留本地 `deploy/.secrets/` 和配套数据卷。日志、验证包和临时实验分别在 `logs/`、`artifacts/releases/`、`target/`，仅在原开发机保留。新克隆请按[开发指南](./docs/operations/本地开发与测试.md)构建。默认仍用平台线程和 12 个数据库连接，独立模拟支付默认关闭。AI 模块另行讨论。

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
| 家庭与隐私 | [会员契约](./backend/sport-tutor-member/src/main/java/com/sporttutor/member/api) 管理家庭和授权。[注销协调器](./backend/sport-tutor-app/src/main/java/com/sporttutor/ops/Closure.java) 按模块收集阻塞项并执行清理 |
| 页面与运维 | [页面上下文](./frontend/src/useWorkspace.js) 与各列表独立加载。[运维控制器](./backend/sport-tutor-app/src/main/java/com/sporttutor/admin/OperationsController.java) 处理投递、告警和审计 |
| 其他写入与查询 | Java 21、Spring Boot 4.1.4、[八模块 Maven 单体](./backend/pom.xml)。从 app 的 Commands.java 看命令分派，从 [Workspace.java](./backend/sport-tutor-app/src/main/java/com/sporttutor/Workspace.java) 看页面查询，Dashboard.java 保留旧聚合。member 管账号与授权，resource 管资源，booking 管排课预约，trade 管交易，teaching 管教学 |
| 独立支付 | [ChannelPump](./backend/sport-tutor-app/src/main/java/com/sporttutor/order/ChannelPump.java) 负责调度。[RemoteJournal](./backend/sport-tutor-trade/src/main/java/com/sporttutor/trade/internal/payment/RemoteJournal.java) 处理主库确认和核对。[模拟服务](./backend/payment-simulator) 使用[独立协议库](./backend/payment-wire)与单独的 MySQL |
| 事务和异步 | common 的 Store.java、app 的 ops/Delivery.java、ops/Work.java 与 ops/JobRunner.java。MySQL 8.4 为业务事实来源，主要用参数化 JDBC，校区用 MyBatis-Plus，另有 Redis 和 RabbitMQ。数据库变更追加 [Flyway 迁移](./backend/sport-tutor-app/src/main/resources/db/migration)，当前到 V40 |

## 本机恢复与验收

[8080 健康检查](http://127.0.0.1:8080/actuator/health)只反映可用性。使用前请核对实际运行的 JAR 与库版本。启动步骤、示例账号和环境依赖见 [README](./README.md)。需重建时先确认占用 JAR 的进程确属本项目，再停止对应实例。Windows 下运行中的 JAR 可能阻塞 clean。

| 场景 | 在仓库根目录执行 |
| --- | --- |
| 源码改动后构建 | `.\deploy\build.ps1` 执行 npm ci、三端构建和 Maven clean verify，H5 随 JAR 交付 |
| 开发服务未启动 | 确认 Docker Desktop 可用，运行 `.\deploy\start.ps1`，访问 [本地应用](http://127.0.0.1:8080/) |
| 主项目发布验证 | 在独立构建目录运行 `.\deploy\test-release.ps1`，需要 Chrome 和空闲的 18080。脚本自行创建及回收临时栈 |
| 预约锁实验 | `.\deploy\test-booking-locks.ps1` 双进程验证锁顺序和故障回滚。可传 `-BaselineJar` 对照 P2，传 `-Samples 100` 做分组采样。与影像实验错开 |
| 教学影像 | `.\deploy\test-media.ps1` 验证写入、撤销、回滚和换钥。与主备演练串行执行。传入可信 P1 包作为 `-BaselineJar` 可复现旧照片升级 |
| 独立支付 | `.\deploy\test-payment.ps1 -WithPeer` 自动验收。需手动体验时改用 `-Interactive`，在 18086 访问合成数据 |
| 日常 QA | 单独终端运行 `.\deploy\start.ps1 -QA`，等 [18080 健康检查](http://127.0.0.1:18080/actuator/health) 返回 UP，再开终端运行 `.\deploy\test.ps1`。需 Chrome，仅使用合成数据 |

[V40 P3 验收](./docs/verification/V40预约锁治理.md)通过 Java 55、客户端 25、HTTP 62、Chrome 22 项。MySQL 在旧包上报告课次与订单循环等待，新包在相同时序下先排队再复核。请区分无时间字段的旧客户端与携带 expectedStarts 的新客户端。

[V40 P2 验收](./docs/verification/V40教学影像治理.md)通过 Java 54、客户端 24、HTTP 62、Chrome 22 项，另有影像并发与主备换钥实验。

[V39 验收](./docs/verification/V39独立模拟支付.md)通过 Java 47、客户端 22、HTTP 61、Chrome 22 项，另核对双库故障、双实例、V37 升级、隔离恢复和重启。小程序完成编译，真机体验待验证。

开发机现有环境见 [V30 联合验收](./docs/verification/V30验证.md)。历史资料按版本查阅[文档导航](./docs/README.md)，各模块的复现实验和端口见[本地测试指南](./docs/operations/本地开发与测试.md)。当前版本请在新隔离栈复验。

## V37 性能结论

列表先校验范围再截页，学员与教学查询已经复验。总览不再自动扫描全部渠道流水，完整双向核对成本仍随账本大小增长。下一步对账提速需覆盖晚到回执、退款、跨日重算和全量校验。下方 V16 持续写入调查使用不同负载，保留原结论。

## 历史性能实验

[V16.1 分层诊断](./docs/operations/V16.1分层压测与根因分析.md)和[离线时间线](./docs/verification/performance/io161/index.html)记录了两轮各 15 分钟的持续写入。V16.2 沿用 V16.1 JAR 与 V16 表结构，仅调整本机 [Compose](./deploy/compose.yaml) 的 InnoDB 刷页参数，保留原提交持久化配置。复验需保留本地 `artifacts/releases/SportTutor-V16.1.zip`。

当时的慢提交窗口伴有共享存储同步变慢，未分别量化物理盘、驱动、WSL2 和 MySQL 调度的影响。若继续调查，分开统计启动与稳态，比较脏页、检查点、停压恢复和连接排队时长。旧实验保留原始数据，新实验另开输出目录。生产参数和容量仍需独立测量。

## 后续协作约定

用户兼顾真实上线和 Java 后端、AI 全栈求职。开发任务由助手主动实现、验证并讲清关键取舍，讨论任务按用户要求控制范围。聊天保留结论、风险和下一步。每轮向 TASKS 追加进展与验证依据，已定规范同步 SPEC，技术收获按需写入[学习笔记](./docs/learning/体育家教技术学习笔记.md#module40)和[模拟面试](./docs/learning/技术讨论与模拟面试.md#interview40)。学习材料以项目中的真实代码路径为引子，核心逻辑用少量伪代码，区分已实现、模拟验证和待接入。
