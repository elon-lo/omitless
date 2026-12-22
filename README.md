# Omitless

为国内出行生成可逐项勾选的行李清单，飞机和火车行程附带官方运输规则提醒。

## 为什么做这个项目

1. 有次坐飞机，过安检时充电宝因为没有 3C 标识被扣了，事后一查才知道民航局 2025 年 6 月底刚出了新规。
2. 每次出门都不知道哪些东西必须带，不是漏带，就是多带一堆用不上的。

列清单可以交给大模型，但安检规则不能直接信它：评测里不给官方原文直接问，四到五成的提醒里有原文中找不到的数字。

所以 Omitless 定了一条硬约束：**合规提醒里的每个数字，都必须在所引用的官方原文里查得到。** 找不到时，正文会自动换成“请查看所引原文”，页面直接展开原文并标出“未通过核对”；没引用本次选中条目的提醒直接删掉。

## 在线体验

[omitless.elonlo.top](https://omitless.elonlo.top)

## 效果演示

### 全流程演示

![Omitless 全流程演示](docs/assets/demo.webp)

### 界面与导出截图

| 合规提醒与官方出处 | 历史推荐清单 |
| :---: | :---: |
| ![合规提醒与官方出处](docs/assets/compliance-citations.png) | ![历史推荐清单](docs/assets/history-plans.png) |
| **清单助手提议确认** | **导出分享海报** |
| ![清单助手提议确认](docs/assets/plan-assistant.png) | ![导出分享海报](docs/assets/export-poster.png) |

<details>
<summary>展开查看完整清单长图示例</summary>

<img src="docs/assets/export-long-image.png" alt="完整清单长图示例" width="480" />

</details>

## 功能

- 按目的地天气、天数、同行人和特殊需求生成行李清单，区分个人、共享和消耗品。
- 飞机和火车行程自动附带安检与携带规则提醒，每条都能直接点开官方原文、来源链接和具体条款。
- 清单支持逐项勾选、跳过不需要的物品及自由增删改，历史推荐清单自动保留每次的准备进度。
- 计划页的清单助手支持用自然语言调整清单（比如“改成只带随身行李”）；助手只给修改提议，勾选确认后才写入。
- 支持把清单导出为分享海报或完整清单长图，方便发给同行人或存手机离线查看。

## 评测结果

### 对照评测：合规提醒里的数字

在 29 个国内测试行程（飞机 17、铁路 7、自驾 5）上各跑 3 遍，统计飞机和铁路行程的合规提醒中含“本次适用官方原文里找不到的数字”的占比（详见[对照评测](omitless-agent/evaluation/ablation-baseline.md)）：

| 方案 | 含原文找不到数字的提醒 | 至少有一条问题提醒的航铁行程（共 24 个） | 自驾误出提醒 |
| --- | --- | --- | --- |
| 不给原文（直接问模型） | **45.7%**（86/188，另一次评测为 40.9%） | 22–24 / 24 | 2–3 条 / 遍 |
| 给原文、不核对 | 0%（0/250，4 遍累计 1/326） | 0 / 24 | 0 |
| 完整链路（原文 + 引用与数字核对） | **0%**（0/250，未通过自动降级展示原文） | 0 / 24 | 0 |

不给原文时被标出的 86 条提醒中，确认写错的 76 条集中在三类“像真的、但张冠李戴或已过时”的数字：把国际航班 1L 透明塑料袋套到国内航班（49 条）、把民航 100–160Wh 电池分档安到铁路（20 条）、沿用 2022 年前已失效的铁路旧规（7 条）。

### 生成质量与检索策略

- **关闭思考的耗时与召回**：在 15 行程基线上，关闭思考使单行程耗时中位数从 35.7 s 降至 12.2 s，输出 tokens 中位数从 8,800 降至 3,550（约降 60%），主题覆盖率保持 100%。扩充到 29 行程连跑 3 遍后，必带物品召回率达 **98.8%–100%**，期望主题覆盖率 **97.5%–100%**，中位耗时 12–16 s。详见[生成质量评测](omitless-agent/evaluation/generation-baseline.md)。
- **放弃向量检索与重排**：在 32 个长尾用例（含 8 个无对应规则的负样本）上对比了别名关键词、稠密向量、BM25、RRF 融合与 Cross-Encoder 重排。精确率要求达到 0.9 时，各语义方法召回率均降至 0.22 以下，且重排在 CPU 上增加约 690 ms 延迟和约 1 GB 镜像体积，因此生产链路改为确定性的 Payload 过滤。详见[检索基线](omitless-agent/evaluation/retrieval-baseline.md)。

## 架构

![Omitless 系统架构图](docs/assets/architecture.svg)

| 模块 | 技术 | 端口 | 职责 |
| --- | --- | --- | --- |
| `omitless-web` | React 18、TypeScript、Vite、TanStack Query、Tailwind | 5173 | 前端；开发时把 `/api` 代理到 8080 |
| `omitless-server` | Java 17、Spring Boot 3.2、MyBatis-Plus、Flyway、PostgreSQL 16、LangChain4j | 8080 | 鉴权（HttpOnly Cookie JWT）、并发与每日额度、持久化、SSE 转发、清单助手 |
| `omitless-agent` | Python 3.10+、FastAPI、LangGraph、OpenAI 兼容接口、Qdrant | 8000 | 查天气、选规则、生成清单、核对与硬规则 |
| `contracts/` | JSON / NDJSON 样例 | — | 三端测试共同读取的接口契约，改动时三端同步 |

一次生成的流程：浏览器 → Java（校验、限流）→ Agent（天气和规则选择并行 → 生成 → 核对，不通过最多修复一次 → 硬规则）→ Java 落库 → 推送结果。

关键设计：

- **按条件选规则，不做向量检索**：用 Qdrant 的 payload 过滤，按交通方式、承运人、行程日期和规则主题选出全部适用条目。向量检索、BM25 和重排都试过，效果不达标，见[检索基线](omitless-agent/evaluation/retrieval-baseline.md)。
- **知识库是官方逐字原文**：22 张知识卡、73 条条目，来自民航局、国家铁路局、公安部、中国铁路和 9 家航司。
- **模型只写条目编号**：提醒的标题、链接和条款由代码按编号从选中条目补全，模型编不出来源。
- **图标类别容错**：模型自造的字符串类别归为 `OTHER` 并记录警告，避免仅因图标类别错误重生成清单；分区、数量、人群与引用仍严格校验。
- **数字核对**：提醒中的数字（含单位、中文写法）必须出现在所引原文中，否则按上面的核心约束降级或删除。
- **硬规则兜底**：模型输出后再执行 10 条代码规则，例如补身份证件、飞机上的充电宝改为随身、剔除打火机。

局限：数字核对只比对数字和单位，拦不住条件写反（例如把“须经批准才能携带”写成“可以携带”）；知识库只收录电池、液体、酒类、火种、锐器、行李额度等常见规则；每周的原文核对只能发现已收录原文的变化，新发布的规则要靠维护者跟进收录。

## 可借鉴的做法

如果你也在做类似应用，这套核对链路或许能直接复用——特别是同时满足下面三个特点的场景：

- 有可以逐字引用的权威原文，例如法规、公告、产品说明书；
- 输出里的数字决定对错，例如额度、容量、期限；
- 每条结论都需要追溯到出处。

核对链路主要在 `omitless-agent/omitless_agent/graph.py` 和 `guardrails.py`。目前只在国内出行规则上做过评测，搬到其他领域时建议重新跑一遍评测。

## 快速开始（Docker）

需要 Docker（含 Compose v2）、大模型 API Key（默认 [DeepSeek](https://platform.deepseek.com/)，也可换成任意 OpenAI 兼容接口，见[变量说明](docs/deployment.md#变量说明)的 `OMITLESS_LLM_*`），以及[和风天气](https://dev.qweather.com/)的 API Host 和认证信息。

```bash
cp .env.example .env
# 编辑 .env，填写 OMITLESS_LLM_API_KEY、OMITLESS_QWEATHER_API_HOST 和一种和风认证
docker compose up -d
```

打开 <http://localhost>，注册账号后即可生成清单。首次启动时，Java 会通过 Flyway 自动建表并导入城市数据，Agent 会自动同步运输规则到 Qdrant，无需手动执行 SQL。

### 必填环境变量

| 变量 | 生效服务 | 说明 |
| --- | --- | --- |
| `OMITLESS_LLM_API_KEY` | Agent、Java | 模型 API Key，Agent 与计划页清单助手共用；助手可用 `OMITLESS_ASSISTANT_ENABLED=false` 关闭 |
| `OMITLESS_QWEATHER_API_HOST` | Agent | 和风天气控制台分配的 API Host，带 `https://` |
| `OMITLESS_QWEATHER_PROJECT_ID`、`OMITLESS_QWEATHER_KEY_ID` | Agent | 和风认证二选一：JWT，私钥放到 `./certs/omitless-qweather.key`；三项齐全时优先使用 |
| `OMITLESS_QWEATHER_API_KEY` | Agent | 和风认证二选一：API KEY。和风从 2027-01-01 起限制这种方式的每日请求量，长期使用请改用 JWT |

服务器部署、换模型、限流和本机开发用到的其余变量见[变量说明](docs/deployment.md#变量说明)。

Agent 在凭据缺失、知识卡有误或连不上 Qdrant 时会拒绝启动，原因见 `docker compose logs omitless-agent`。部署到服务器见[服务器部署](docs/deployment.md)。

只支持单实例部署：生成与清单助手的并发槽位保存在 Java 进程内存中，部署多个 Java 实例时各算各的，并发上限会失效。

## 本机开发

1. 启动数据库和规则库：

   ```bash
   docker compose up -d postgres qdrant
   ```

2. 配置环境变量：
   - Agent 读取仓库根目录的 `.env`，连接地址按[变量说明](docs/deployment.md#本机开发)的“本机开发”一节填写。
   - Java 不读取 `.env`，需要在 IDE 或 shell 里注入 `POSTGRES_PASSWORD`、`OMITLESS_INTERNAL_SERVICE_TOKEN`（与 Agent 一致），以及 `OMITLESS_LLM_API_KEY`（清单助手默认启用，缺 Key 时拒绝启动；不需要助手时设 `OMITLESS_ASSISTANT_ENABLED=false`）。不设 `OMITLESS_JWT_SECRET` 时，会自动生成到 `omitless-server/.local/jwt-secret`。

3. 分别启动三个进程：

   ```text
   # 终端 1：Python Agent（8000）
   cd omitless-agent
   pip install -r requirements-dev.txt
   python -m uvicorn omitless_agent.api:create_app --factory --host 127.0.0.1 --port 8000 --workers 1
   
   # 终端 2：Java（8080）
   cd omitless-server
   mvn spring-boot:run
   
   # 终端 3：Web（5173）
   cd omitless-web
   npm install
   npm run dev
   ```

修改知识卡后重启 Agent 即可，它会自动重建 Qdrant 集合。

可选：要用 LangSmith 追踪，在 shell 中导出 `LANGSMITH_TRACING=true` 和 `LANGSMITH_API_KEY`（Agent 不会从 `.env` 转交给 LangChain）。开启后提示词会上传到 LangSmith。

## 测试

```bash
cd omitless-server && mvn test                        # 含 ArchUnit 架构检查和契约样例
cd omitless-agent && python -m pytest -q
cd omitless-web && npm run test && npm run build
```

另有三套调用真实模型的评测，默认不跑，会产生费用：

```bash
cd omitless-agent && python evaluation/evaluate_generation.py --modes no_thinking --concurrency 1 --min-interval 10
cd omitless-agent && python evaluation/evaluate_ablation.py --bare-runs 3 --full-runs 3 --min-interval 3
cd omitless-server && mvn test -Dgroups=eval -Dsurefire.excludedGroups=
```

报告写到各目录下的 `*-report.json`（不入库），结论见 `omitless-agent/evaluation/*-baseline.md`。

## 文档

- [知识库说明](omitless-agent/knowledge/README.md)：收录范围、字段含义、新增或更新知识卡的流程。仓库每周自动核对一次官方原文。
- [服务器部署与运维](docs/deployment.md)：部署、账号管理、日志排查、备份。
- 评测基线：[对照评测](omitless-agent/evaluation/ablation-baseline.md)、[生成质量](omitless-agent/evaluation/generation-baseline.md)、[检索](omitless-agent/evaluation/retrieval-baseline.md)。
- [接口契约样例](contracts/)

## 免责声明

Omitless 生成的清单与合规提醒仅供出行准备参考，不构成法律意见。运输规则可能随时调整，能否携带以承运人和官方机构的最新发布及现场安检要求为准。

## 数据来源

- 官方运输规则摘录自民航局、国家铁路局、公安部、中国铁路及各航司公开页面，详见[知识库说明](omitless-agent/knowledge/README.md)。
- 国内城市列表数据（`V2__geo_city.sql`）整理自和风天气 [LocationList](https://github.com/qwd/LocationList)。

## 许可证

[MIT License](LICENSE)
