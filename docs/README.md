# SportTutor 文档导航

[项目首页](../README.md) · [开发交接](../HANDOFF.md) · [工程规范](../SPEC.md) · [开发历程](../TASKS.md)

第一次运行可从[本地开发与测试](./operations/本地开发与测试.md)开始。判断一项功能是否已经可用，先看[交付与验证](./project/交付与验证.md)和[业务与技术差距核对](./project/业务与技术差距核对.md)。设计文档中包含尚未实施的功能。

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
| 系统设计 | [技术选型与模块化单体](./architecture/技术选型与模块化单体架构设计.md) · [生产级能力](./architecture/生产级能力设计.md) |
| 数据与中间件 | [数据库规范](./architecture/数据库设计与规范.md) · [唯一 ID](./architecture/唯一ID生成方案.md) · [Redis 与 RabbitMQ](./architecture/Redis与RabbitMQ技术选型及使用边界.md) |
| 部署与恢复 | [本地开发与测试](./operations/本地开发与测试.md) · [运维演练手册](./operations/运维演练手册.md) |
| 性能分析 | [持续压测与优化](./operations/V16持续压测诊断与优化.md) · [分层压测与根因分析](./operations/V16.1分层压测与根因分析.md) |
| 技术复盘 | [学习笔记](./learning/体育家教技术学习笔记.md) · [技术讨论与模拟面试](./learning/技术讨论与模拟面试.md) |

## 验收资料

[最新回归](./verification/V16.2验证.txt) · [历次验证](./verification/) · [四种身份截图](./verification/screenshots/) · [压测汇总](./verification/performance/) · [分层时间线](./verification/performance/io161/index.html)

HTML 原型和交互图请在克隆后用浏览器打开。原型使用浏览器本地模拟数据。离线图表读取已归档的实验结果。

开发机将运行日志写入 `logs/`，历史交付包和原始采样保留在 `artifacts/`。QA 压测沿用 `验证记录/` 作为临时输出目录，独立实验在 `target/` 中运行。只将核对过的验收资料归档到 `docs/verification/`，避免新测试覆盖历史证据。
