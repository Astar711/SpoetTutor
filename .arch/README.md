# ADD 架构源图

先打开[图谱阅读页](../docs/architecture/ADD架构图谱.md)或[复杂度审查](../docs/architecture/V40架构与复杂度审查.md)。本目录只维护当前实现。一项规则尽量只放在对应机制图里，主干图只说明它与谁协作。历史看 Git，候选方案在讨论确认后再进入现状图。

## 最小维护流程

先看本次变更影响哪个业务概念、数据写入者或异常出口。原地改对应的 Mermaid 源图，前三行注释依次给出标题、阅读提示、源码证据。证据用唯一 Java 文件名或仓库相对路径。每个图的文件名应全局唯一。业务主线放在领域目录，状态机、时序和并发协议放在 impl 子目录。只涉及语法或排版时无需新增图。

两个可执行约束使用固定语法。system/modules.mmd 以小写模块标识声明节点，每行一条直接依赖箭头。trade/impl/order.mmd 使用状态名，每行一条迁移，允许附中文说明。其他图需人工对照源码与行为用例。阅读页由脚本生成，不能单独编辑。

从仓库根目录执行。基础检查要求 Python 3.9+ 标准库。完整校验还需同一份源码完成 [Maven clean verify](../README.md) 并配置 JDK 21 的 JAVA_HOME 或 PATH。

```powershell
python deploy/architecture/model.py --write
python -m unittest discover -s deploy/architecture
python deploy/architecture/model.py --compiled
python deploy/architecture/audit.py
```

只读检查用 `python deploy/architecture/model.py`。源码与图不一致时先查缺失的边或职责，不要机械地把错误写进图。SQL 扫描只用于缩小走查范围，星号表示匹配到多模块写入语句。

## 可选离线阅读

构建后使用前端已有的 Playwright 和本地 Chrome。额外渲染器只装在忽略的 target 下。先确认上面的图谱检查通过，然后执行以下命令。

```powershell
npm.cmd install --prefix target/v40-tools --no-save --no-package-lock --ignore-scripts --no-audit --no-fund mermaid@11.12.2
node deploy/architecture/render.cjs
```

打开 `artifacts/architecture/SportTutor-ADD.html`。可切换图、缩放、点击模块查看直接依赖及被依赖关系。页面已内嵌图形，阅读无需联网。源码链接相对于原目录，移动文件后链接可能失效。离线快照不入库。
