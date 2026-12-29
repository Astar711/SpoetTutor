# SportTutor 文档导航

[项目首页](../README.md) · [开发交接](../HANDOFF.md) · [工程规范](../SPEC.md) · [开发历程](../TASKS.md)

第一次运行可从[本地开发与测试](./operations/本地开发与测试.md)开始。判断一项功能是否已经可用，先看[交付与验证](./project/交付与验证.md)和[业务与技术差距核对](./project/业务与技术差距核对.md)。设计文档中包含尚未实施的功能。

## 版本与复验

当前归档为 [v40.0.0](https://github.com/Astar711/SpoetTutor/tree/v40.0.0)。已有数据请先读 [V40 升级与复验](./operations/V40升级与复验.md)。V40 各阶段按开发顺序列出，保留当时的验证结果。

| 版本 | 验收与交付 | 学习材料 |
| --- | --- | --- |
| V40 架构基线 | [ADD 图谱](./architecture/ADD架构图谱.md) · [复杂度审查](./architecture/V40架构与复杂度审查.md) · [验证](./verification/V40架构治理验证.md) | [技术笔记 69](./learning/体育家教技术学习笔记.md#module40) · [面试 216～223](./learning/技术讨论与模拟面试.md#interview40) |
| V40 P1 | [渠道图](./architecture/ADD架构图谱.md#channel) · [接口契约](./project/V17订单接口.md#channel-read) · [对照实验](./verification/V40订单渠道投影.md) | [技术笔记 70](./learning/体育家教技术学习笔记.md#module40-p1) · [面试 224～229](./learning/技术讨论与模拟面试.md#interview40-p1) |
| V40 P2 | [影像图](./architecture/ADD架构图谱.md#photo) · [接口契约](./project/V20教学履约与成长档案接口.md#photo) · [并发、故障与迁移](./verification/V40教学影像治理.md) | [技术笔记 71](./learning/体育家教技术学习笔记.md#module40-p2) · [面试 230～236](./learning/技术讨论与模拟面试.md#interview40-p2) |
| V40 P3 | [调课图](./architecture/ADD架构图谱.md#reschedule) · [接口](./project/V18预约与课表接口.md#change) · [并发对照](./verification/V40预约锁治理.md) | [技术笔记 72](./learning/体育家教技术学习笔记.md#module40-p3) · [面试 237～244](./learning/技术讨论与模拟面试.md#interview40-p3) |
| [v39.0.0](https://github.com/Astar711/SpoetTutor/tree/v39.0.0) | [V38 并发与 JVM](./verification/V38并发与JVM实验.md) · [V39 独立模拟支付](./verification/V39独立模拟支付.md) · [升级与复验](./operations/V39升级与复验.md) | [技术笔记 67～68](./learning/体育家教技术学习笔记.md#module38) · [面试 204～215](./learning/技术讨论与模拟面试.md#interview38) |
| [v37.0.0](https://github.com/Astar711/SpoetTutor/tree/v37.0.0) | [数据库与性能审查](./verification/V30数据库与性能专项审查.md) → [V31～V37 复验](./verification/V31至V37验证.md) → [发布与恢复](./operations/V37发布与恢复.md) | [技术笔记 59～66](./learning/体育家教技术学习笔记.md#db-audit30) · [面试 176～203](./learning/技术讨论与模拟面试.md#interview-db-audit30) |
| V27～V30 | [家庭授权、模块边界、页面加载与任务接管](./verification/V30验证.md) | [家庭与工作区](./learning/体育家教技术学习笔记.md#module27) · [多实例任务](./learning/体育家教技术学习笔记.md#module30) · [面试 164～175](./learning/技术讨论与模拟面试.md#interview27) |
| [v26.0.0](https://github.com/Astar711/SpoetTutor/tree/v26.0.0) | [V22～V26 版本归档与复验](./verification/V26验证.md) | [资源到运营](./learning/体育家教技术学习笔记.md#module22) · [面试 151～163](./learning/技术讨论与模拟面试.md#interview22) |

## 业务设计

| 场景 | 阅读顺序 |
| --- | --- |
| 了解平台 | [需求](./business/需求.md) → [整体业务](./business/整体业务设计.md) → [早期交互原型](./prototype/SportTutor.html) |
| 账号与资源 | [统一用户体系](./business/统一用户体系设计.md) · [基础与运营管理](./business/基础与运营管理体系设计.md) |
| 售课与预约 | [课程建模](./business/课程体系业务建模.md) → [定价与权益](./business/课程定价与权益体系设计.md) → [排课与预约](./business/排课与预约体系设计.md) |
| 交易与履约 | [订单与支付](./business/订单与支付体系设计.md) · [营销](./business/营销体系设计.md) · [教学与成长](./business/教学与学员成长体系设计.md) · [财务与教练结算](./business/财务与教练结算体系设计.md) |

## 工程与运维

| 主题 | 资料 |
| --- | --- |
| 项目进度 | [开发路线与里程碑](./project/项目开发路线与里程碑.md) · [交付与验证](./project/交付与验证.md) · [差距核对](./project/业务与技术差距核对.md) |
| 系统设计 | [ADD 架构源图](../.arch/README.md) · [技术选型与模块化单体](./architecture/技术选型与模块化单体架构设计.md) · [生产级能力](./architecture/生产级能力设计.md) |
| 数据与中间件 | [数据库规范](./architecture/数据库设计与规范.md) · [唯一 ID](./architecture/唯一ID生成方案.md) · [Redis 与 RabbitMQ](./architecture/Redis与RabbitMQ技术选型及使用边界.md) |
| 部署与恢复 | [V40 升级与复验](./operations/V40升级与复验.md) · [本地开发与测试](./operations/本地开发与测试.md) · [运维演练手册](./operations/运维演练手册.md) |
| 性能分析 | [JVM 对照实验](./verification/V38并发与JVM实验.md) · [数据库审查](./verification/V30数据库与性能专项审查.md) · [持续压测与优化](./operations/V16持续压测诊断与优化.md) · [分层压测与根因分析](./operations/V16.1分层压测与根因分析.md) |
| 技术复盘 | [基础专题与自测](./learning/技术笔记.md) · [版本学习笔记](./learning/体育家教技术学习笔记.md) · [技术讨论与模拟面试](./learning/技术讨论与模拟面试.md) |

## 验收资料

[V21 财务与薪酬](./project/V21财务与薪酬接口.md) · [V21 对账和故障实验](./verification/V21验证.md) · [财务技术笔记](./learning/体育家教技术学习笔记.md#finance21a) · [财务模拟面试](./learning/技术讨论与模拟面试.md#interview21)

[V20 教学履约与成长档案](./project/V20教学履约与成长档案接口.md) · [V20 回归和万条历史实验](./verification/V20验证.md) · [教学技术笔记](./learning/体育家教技术学习笔记.md#teach20a) · [教学模拟面试](./learning/技术讨论与模拟面试.md#interview20)

[V19 课时卡与权益](./project/V19课时卡与权益接口.md) · [V19 万卡查询与核销回滚](./verification/V19验证.md) · [V18 预约与课表接口](./project/V18预约与课表接口.md) · [V18 回归与十万课次](./verification/V18验证.md) · [V17 订单与退款接口](./project/V17订单接口.md) · [V17 回归与百万订单](./verification/V17验证.md) · [V16.2 历史回归](./verification/V16.2验证.txt) · [历次验证](./verification/) · [四种身份截图](./verification/screenshots/) · [压测汇总](./verification/performance/) · [分层时间线](./verification/performance/io161/index.html)

HTML 原型和交互图请在克隆后用浏览器打开。原型使用浏览器本地模拟数据。离线图表读取已归档的实验结果。

开发机将运行日志写入 `logs/`，历史交付包和原始采样保留在 `artifacts/`。QA 压测沿用 `验证记录/` 作为临时输出目录，独立实验在 `target/` 中运行。只将核对过的验收资料归档到 `docs/verification/`，避免新测试覆盖历史证据。
