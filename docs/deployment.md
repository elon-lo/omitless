# 服务器部署

本文说明如何在云服务器上部署：真实调用 DeepSeek 和和风天气，开放自助注册，成本由全站每日生成上限兜底，HTTPS 由部署者自行配置的反向代理提供（nginx、Caddy 等，见第 4 节）。

服务器与本机使用同一份 `docker-compose.yml`，差异全部写在 `.env` 中：切换到 `prod` 配置、设置数据库密码与内部服务令牌、调整 Web 端口。

## 目录

1. [编排概览](#1-编排概览)
2. [前提](#2-前提)
3. [准备 .env 与天气私钥](#3-准备-env-与天气私钥)
4. [反向代理与 HTTPS](#4-反向代理与-https)
5. [首次部署](#5-首次部署)
6. [创建与管理账号](#6-创建与管理账号)
7. [冒烟检查](#7-冒烟检查)
8. [更新发布](#8-更新发布)
9. [更新知识库](#9-更新知识库)
10. [运维](#10-运维)

以下命令都在服务器上的仓库根目录执行。

## 1. 编排概览

| 服务 | 作用 | 宿主机端口 |
| --- | --- | --- |
| `postgres` | PostgreSQL 16，业务库 | `127.0.0.1:${POSTGRES_PUBLISHED_PORT:-5432}` |
| `qdrant` | Qdrant 规则库，固定 `v1.19.2`，只存规则条目，供 Agent 访问 | `127.0.0.1:${QDRANT_PUBLISHED_PORT:-6333}` |
| `omitless-agent` | Python Agent：天气、法规检索、DeepSeek 生成、Guardrail、硬规则；启动时自动同步知识库 | 不发布 |
| `omitless` | Java 网关：认证、限流、持久化、SSE 代理；计划页清单助手直接调用 DeepSeek | 不发布 |
| `omitless-web` | 前端静态页面和容器内 nginx，`/api/` 转发给 Java | `${OMITLESS_WEB_BIND:-127.0.0.1}:${OMITLESS_WEB_PORT:-80}` |

- 编排的项目名固定为 `omitless`，容器、网络和数据卷都带这个前缀，例如 `omitless_omitless-postgres-data`。
- PostgreSQL 与 Qdrant 只绑定 `127.0.0.1`，方便本机开发直连；服务器上外网访问不到。
- **JWT 签名密钥没有默认值**：`.env` 不设置 `OMITLESS_JWT_SECRET` 时，Java 首次启动生成随机密钥，写入 `omitless_omitless-server-data` 卷中的 `/app/data/jwt-secret`，之后每次启动都读取它。这是唯一能被外网利用的密钥（知道它就能伪造任何用户的登录令牌），所以不给公开默认值。
- **数据库密码与内部服务令牌带有公开的默认值**：PostgreSQL 只绑定服务器本机，Agent 不发布端口，两者都无法从外网直接使用；服务器上仍建议按第 3 节改掉。
- 每个容器的日志按 20MB × 5 个文件轮转，避免长期运行占满磁盘。

## 2. 前提

- 服务器已安装 Docker Engine 和 Docker Compose v2（`docker compose version` 能输出版本，建议 v2.20 及以上；编排使用了顶层 `name` 字段）。
- 域名已解析到服务器，并准备好为该域名提供 HTTPS 的反向代理（nginx、Caddy 或云负载均衡均可），证书由部署者自行申请，要求与示例见第 4 节。`prod` 配置下登录 Cookie 带 `Secure` 标记，只能通过 HTTPS 使用。
- 运行时能访问 DeepSeek 与和风天气控制台分配的 API Host。
- 已在服务器上克隆本仓库。

## 3. 准备 .env 与天气私钥

从 `.env.example` 复制出仓库根目录的 `.env`（`docker compose` 从这里读取变量），服务器上至少写入：

```dotenv
# 服务器必填：prod 配置强制 Cookie 带 Secure
SPRING_PROFILES_ACTIVE=prod
# 建议设置：用 openssl rand -hex 32 分别生成，两项互不相同
POSTGRES_PASSWORD=
OMITLESS_INTERNAL_SERVICE_TOKEN=
# JWT 密钥可以不填，留空时 Java 首次启动自动生成
# web 容器的本机端口，与反向代理配置一致，避开反向代理占用的 80/443
OMITLESS_WEB_PORT=8088

# 必填：大模型与和风天气凭据（默认接 DeepSeek，换厂商见变量说明）
OMITLESS_LLM_API_KEY=
OMITLESS_QWEATHER_API_HOST=
# 和风天气认证二选一：JWT 填项目 ID 与凭据 ID（私钥见下文），或只填 API KEY
OMITLESS_QWEATHER_PROJECT_ID=
OMITLESS_QWEATHER_KEY_ID=
OMITLESS_QWEATHER_API_KEY=
```

生成随机值：

```bash
openssl rand -hex 32
```

写好后收紧权限：

```bash
chmod 600 .env
```

### 修改数据库密码

`POSTGRES_PASSWORD` 只在 postgres 数据卷首次初始化时写入数据库，之后修改 `.env` 不会改变库内密码。已经启动过一次再改（例如先用编排默认密码启动，后来才在 `.env` 中设置），Java 启动时会报 `password authentication failed for user "omitless"`。库里有要保留的数据时，把库内密码改成 `.env` 中的新值：

```bash
docker compose exec postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB"'
# 在 psql 中执行 \password，按提示输入两次新密码后 \q 退出
docker compose up -d
```

容器内经本地 socket 连接不需要密码；用 `\password` 而不是 `ALTER USER ... PASSWORD`，密码不会留在 shell 和 psql 历史中。库里没有要保留的数据时，也可以只删除数据库卷，重新启动时按新密码初始化：

```bash
docker compose down
docker volume rm omitless_omitless-postgres-data
docker compose up -d
```

不要用 `docker compose down -v`，它会把 Qdrant 和 JWT 密钥所在的数据卷一起删除。

### 变量说明

容器只接收编排文件中列出的变量，`.env` 里其他变量不会生效。

“生效服务”指变量最终被哪个进程读取：`Agent`、`Java`，或只由 `Compose` 用来配置容器与端口。

#### 必填：模型与天气

| 变量 | 服务器必填 | 默认值 | 生效服务 | 说明 |
| --- | --- | --- | --- | --- |
| `OMITLESS_LLM_API_KEY` | 是 | — | Agent、Java | 模型 API Key，Agent 与 Java 的计划页清单助手共用；编排同时传给两个容器，助手启用时 Java 缺 Key 拒绝启动 |
| `OMITLESS_QWEATHER_API_HOST` | 是 | — | Agent | 和风天气控制台分配的 API Host，带 `https://` |
| `OMITLESS_QWEATHER_PROJECT_ID` | 二选一 | — | Agent | 和风天气项目 ID，JWT 认证用 |
| `OMITLESS_QWEATHER_KEY_ID` | 二选一 | — | Agent | 和风天气凭据 ID，JWT 认证用 |
| `OMITLESS_QWEATHER_PRIVATE_KEY_FILE` | 否 | `certs/omitless-qweather.key` | Agent | Ed25519 私钥文件，相对仓库根目录，JWT 认证用；也可用 `OMITLESS_QWEATHER_PRIVATE_KEY` 直接填写 |
| `OMITLESS_QWEATHER_API_KEY` | 二选一 | — | Agent | 和风天气 API KEY，JWT 三项不全时使用 |

和风天气认证有两种方式：项目 ID、凭据 ID 和私钥都配齐时使用 JWT（官方推荐），否则使用 API KEY（官方自 2027-01-01 起限制 API KEY 的每日请求量）。两种都没配齐时 Agent 拒绝启动，避免在没有天气数据的情况下静默运行；启动日志的 `authMode` 显示实际使用的方式。运行中逐日预报或预警接口出错时只标记对应一项不可用，两项都失败才记录 `WEATHER_UNAVAILABLE`，生成仍能完成。

#### 服务器部署

| 变量 | 服务器必填 | 默认值 | 生效服务 | 说明 |
| --- | --- | --- | --- | --- |
| `SPRING_PROFILES_ACTIVE` | 是 | `dev` | Java | 服务器设为 `prod`：认证 Cookie 强制带 `Secure` |
| `POSTGRES_PASSWORD` | 建议 | 公开默认值 | Compose、Java | 数据库密码，首次启动后修改需要同时改库内密码，见[修改数据库密码](#修改数据库密码) |
| `POSTGRES_USER` / `POSTGRES_DB` | 否 | `omitless` | Compose、Java | 数据库用户名与库名，首次启动后不要再改 |
| `OMITLESS_JWT_SECRET` | 否 | 自动生成 | Java | JWT 签名密钥，至少 32 个字符；留空时使用数据卷中自动生成的密钥；更换后所有人需要重新登录 |
| `OMITLESS_INTERNAL_SERVICE_TOKEN` | 建议 | 公开默认值 | Agent、Java | Java 调用 Agent 的内部令牌，两边共用 |
| `OMITLESS_WEB_BIND` / `OMITLESS_WEB_PORT` | 否 | `127.0.0.1` / `80` | Compose | web 容器在宿主机上绑定的地址与端口；经反向代理访问时保持 `127.0.0.1`，不要直接改为 `0.0.0.0` 对外暴露，否则客户端可伪造 `X-Forwarded-For` 绕过注册 IP 限流 |
| `POSTGRES_PUBLISHED_PORT` / `QDRANT_PUBLISHED_PORT` | 否 | `5432` / `6333` | Compose | 数据库与规则库在宿主机本机上的端口，与宿主机已有服务冲突时修改 |

#### 模型与天气（选填）

| 变量 | 服务器必填 | 默认值 | 生效服务 | 说明 |
| --- | --- | --- | --- | --- |
| `OMITLESS_LLM_BASE_URL` | 否 | `https://api.deepseek.com` | Agent、Java | 任意 OpenAI 兼容的 Chat Completions 接口，须支持 `response_format=json_object` 与工具调用；Agent 与清单助手共用 |
| `OMITLESS_LLM_MODEL` | 否 | `deepseek-flash` | Agent、Java | 生成模型，清单助手使用同一模型；评测数字均在默认模型上得出，换模型后建议重跑评测 |
| `OMITLESS_LLM_EXTRA_BODY` | 否 | 空（即 `{"thinking":{"type":"disabled"}}`） | Agent、Java | 合并进请求体的厂商专有参数（JSON 对象），Agent 与清单助手共用，是否思考由这里发出的参数决定；各厂商写法见下方[思考开关](#思考开关) |
| `OMITLESS_LLM_MAX_TOKENS` | 否 | `8192` | Agent | 输出上限，开启思考时思考过程也计入，建议 `32000`；被截断时生成直接失败、不修复 |
| `OMITLESS_LLM_TIMEOUT` | 否 | `50` | Agent | 单次模型调用超时（秒），开启思考时建议 `120`；调大时同步检查 `OMITLESS_SSE_TIMEOUT_SECONDS` |
| `OMITLESS_QWEATHER_REQUEST_TIMEOUT_SECONDS` | 否 | `4` | Agent | 和风天气单次请求超时（秒） |
| `LANGSMITH_TRACING` / `LANGSMITH_API_KEY` | 否 | `false` / 空 | Agent | 开启 LangSmith 追踪模型调用和图执行；提示词（含出行备注）会上传到 LangSmith；本机运行 Agent 时须在 shell 中导出，Agent 不从 `.env` 转交 |

#### 思考开关

`OMITLESS_LLM_EXTRA_BODY` 填 `{}` 时不附加任何参数，按厂商默认。各厂商的写法：

| 厂商 | 关闭思考 | 开启思考 | 备注 |
| --- | --- | --- | --- |
| DeepSeek V4 及以后 | 留空，等于 `{"thinking":{"type":"disabled"}}` | `{"thinking":{"type":"enabled"}}` | |
| GLM-5.2 | 留空，同 DeepSeek | `{"thinking":{"type":"enabled"}}` | GLM-5.3 及以后强制思考，无法关闭 |
| GPT-5.6 及以后 | `{"reasoning_effort":"none"}` | 不能开启 | 开启后接口不接受请求固定带的 `temperature` |
| Gemini 3.7 及以后 | 无法关闭 | 最低填 `{"reasoning_effort":"minimal"}` | |
| Qwen3.8 及以后 | `{"enable_thinking":false}` | `{"enable_thinking":true}` | 仅思考的模型（如 `qwen3.8-2.4t-a95b`）无法关闭 |

无法关闭思考的模型按开启思考调大 `OMITLESS_LLM_MAX_TOKENS` 与 `OMITLESS_LLM_TIMEOUT`。清单助手也会带上这些参数，不要开启思考：助手的工具调用只在关闭思考时评测过。助手与生成链路共用同一个模型，选用无法关闭思考的厂商前，先跑助手评测并检查单次请求是否逼近 `OMITLESS_ASSISTANT_TIMEOUT_SECONDS`（默认 30 秒），调大时受 135 秒总预算约束，见 `AssistantProperties.timeoutSeconds`。DeepSeek 开启思考后输出约为 2.5 倍、耗时约为 3 倍，评测见 `omitless-agent/evaluation/generation-baseline.md`。

#### 限流与超时（选填）

| 变量 | 服务器必填 | 默认值 | 生效服务 | 说明 |
| --- | --- | --- | --- | --- |
| `OMITLESS_GENERATION_CONCURRENCY` | 否 | `2` | Java | 同时进行的生成任务数，只由 Java 控制 |
| `OMITLESS_USER_DAILY_GENERATION_LIMIT` | 否 | `10` | Java | 单用户每日生成尝试上限，按北京时间自然日统计，失败和取消也计入 |
| `OMITLESS_GLOBAL_DAILY_GENERATION_LIMIT` | 否 | `100` | Java | 全站每日生成尝试上限，统计口径同上，`0` 表示不限；开放注册后这是控制成本的最后一道闸 |
| `OMITLESS_ASSISTANT_ENABLED` | 否 | `true` | Java | 计划页清单助手开关，`false` 时助手接口返回“助手未启用”，其余功能不受影响；启用时 `OMITLESS_LLM_API_KEY` 为空 Java 拒绝启动 |
| `OMITLESS_ASSISTANT_USER_DAILY_LIMIT` | 否 | `30` | Java | 单用户每日清单助手对话轮次上限，按北京时间自然日统计，失败与超时也计入，与生成额度分开 |
| `OMITLESS_ASSISTANT_GLOBAL_DAILY_LIMIT` | 否 | `300` | Java | 全站每日清单助手对话轮次上限，统计口径同上，`0` 表示不限 |
| `OMITLESS_SSE_TIMEOUT_SECONDS` | 否 | `270` | Java | 生成连接超时（秒），须大于“天气 8 秒 + 两次模型调用 + 保存”，预算说明见 `GenerationProperties` |
| `OMITLESS_LOGIN_FAILURE_LIMIT` / `OMITLESS_LOGIN_WINDOW_MINUTES` | 否 | `5` / `10` | Java | 同一用户名在窗口内允许的登录失败次数 |
| `OMITLESS_REGISTER_LIMIT` / `OMITLESS_REGISTER_WINDOW_MINUTES` | 否 | `5` / `1440` | Java | 同一客户端 IP 在窗口内允许成功注册的账号数，防止批量注册耗尽全站额度；客户端 IP 取自反向代理写入的 `X-Forwarded-For` |

#### 国内服务器构建加速（选填）

构建镜像时，web、Java、Agent 分别从 npm、Maven 中央仓库和 PyPI 下载依赖，默认都是官方源，国内服务器下载很慢甚至超时。在 `.env` 中换成国内镜像即可，只影响构建，修改后执行 `docker compose build` 生效。

| 变量 | 服务器必填 | 默认值 | 生效服务 | 说明 |
| --- | --- | --- | --- | --- |
| `NPM_REGISTRY` | 否 | `https://registry.npmjs.org` | Compose（web 构建） | 国内可填 `https://registry.npmmirror.com` |
| `PIP_INDEX_URL` | 否 | `https://pypi.org/simple` | Compose（Agent 构建） | 阿里云 `https://mirrors.aliyun.com/pypi/simple/`，腾讯云 `https://mirrors.cloud.tencent.com/pypi/simple` |
| `MAVEN_MIRROR` | 否 | `https://repo.maven.apache.org/maven2` | Compose（Java 构建） | 替换 Maven 中央仓库；阿里云 `https://maven.aliyun.com/repository/public`，腾讯云 `https://mirrors.cloud.tencent.com/nexus/repository/maven-public/` |

基础镜像（Docker Hub）不经过这几个变量，国内服务器直连通常拉不下来，要在服务器的 Docker 守护进程中配置镜像加速，地址见云厂商控制台。腾讯云服务器可以直接用 `https://mirror.ccs.tencentyun.com`，它只能在腾讯云内网访问，不占公网带宽。已有 `/etc/docker/daemon.json` 时把 `registry-mirrors` 合并进去，没有时：

```bash
cat > /etc/docker/daemon.json <<'EOF'
{
  "registry-mirrors": ["https://mirror.ccs.tencentyun.com"]
}
EOF
systemctl daemon-reload && systemctl restart docker
docker info | grep -A1 'Registry Mirrors'
```

依赖下载结果在镜像构建缓存中：`pom.xml`、`requirements.txt`、`package-lock.json` 和镜像地址都不变时，再次构建不会重新下载。

#### 本机开发

以下变量只在本机直接运行 Java 或 Agent 时使用；Compose 中已固定为容器内地址，在 `.env` 里填写不生效。

| 变量 | 默认值 | 生效服务 | 说明 |
| --- | --- | --- | --- |
| `QDRANT_URL` | `http://localhost:6333` | Agent | 规则库地址 |
| `POSTGRES_URL` | `jdbc:postgresql://localhost:5432/omitless?stringtype=unspecified` | Java | 数据库 JDBC 地址 |
| `OMITLESS_AGENT_BASE_URL` | `http://localhost:8000` | Java | Agent 地址 |

Java 不读取 `.env`，本机运行时要在 IDE 或 shell 里注入 `POSTGRES_PASSWORD`（编排默认 `omitless_local_password`）和 `OMITLESS_INTERNAL_SERVICE_TOKEN`（须与 Agent 一致）；不设 `OMITLESS_JWT_SECRET` 时，JWT 密钥自动生成在 `omitless-server/.local/jwt-secret`。清单助手默认启用，本机还要注入 `OMITLESS_LLM_API_KEY`（换厂商时连同 `OMITLESS_LLM_BASE_URL`、`OMITLESS_LLM_MODEL`、`OMITLESS_LLM_EXTRA_BODY`），缺 Key 时 Java 拒绝启动；不需要助手时注入 `OMITLESS_ASSISTANT_ENABLED=false`，助手接口返回“助手未启用”。

### 天气私钥

使用 API KEY 认证时跳过本节。把和风天气控制台下载的 Ed25519 私钥放到 `certs/omitless-qweather.key`。`certs/` 目录以只读方式挂载进 Agent 容器，已被 `.gitignore` 排除，也不在任何镜像的构建上下文中，不会进入 Git 或镜像。

```bash
mkdir -p certs
chmod 700 certs
# 把私钥文件上传到 certs/omitless-qweather.key 后
chmod 600 certs/omitless-qweather.key
```

## 4. 反向代理与 HTTPS

编排只提供 HTTP：web 容器绑定在本机的 `OMITLESS_WEB_PORT` 端口。HTTPS 由部署者在前面配置反向代理提供，nginx、Caddy 或云负载均衡都可以，证书自行申请。无论用哪种，反向代理都要满足以下四条：

1. **对外提供 HTTPS，并把 HTTP 跳转到 HTTPS**：`prod` 配置下登录 Cookie 带 `Secure`，经 HTTP 访问时浏览器会丢弃它，注册或登录成功后，后续请求仍提示未登录。
2. **用访问者的直连 IP 覆盖 `X-Forwarded-For`，不要追加**：客户端自己伪造的头会被丢掉，Java 按这个地址限制每个 IP 注册的账号数（`OMITLESS_REGISTER_LIMIT`）。
3. **不缓冲响应**：生成进度通过 SSE 推送，缓冲会让进度攒到最后才一起出现。
4. **读超时不小于 135 秒**：与 web 容器内 nginx 一致，原因见 nginx 示例后的说明。

### nginx

在域名现有的 HTTPS `server` 块中加入（证书相关配置保持不变，端口与 `OMITLESS_WEB_PORT` 一致）：

```nginx
location / {
    proxy_pass http://127.0.0.1:8088;
    proxy_set_header Host $host;
    # 覆盖而不是追加，原因见下文
    proxy_set_header X-Forwarded-For $remote_addr;
    proxy_set_header X-Forwarded-Proto $scheme;
    # 生成进度通过 SSE 推送，关闭缓冲才能逐条送到浏览器
    proxy_http_version 1.1;
    proxy_set_header Connection '';
    proxy_buffering off;
    proxy_read_timeout 160s;
}
```

检查并重新加载：

```bash
sudo nginx -t && sudo systemctl reload nginx
```

- **为什么用 `X-Forwarded-For $remote_addr` 覆盖**：覆盖而不是追加 `$proxy_add_x_forwarded_for`，客户端自己伪造的头会被丢掉，Java 拿到的始终是访问者的真实 IP。Java 按这个地址限制每个 IP 注册的账号数（`OMITLESS_REGISTER_LIMIT`）。
- **为什么读超时取 160 秒**：读超时是两次读到数据之间的最长间隔，不是整个请求的时长。Java 在生成期间每 15 秒发送一次 SSE 心跳，所以大于 15 秒即可，160 秒留足余量，不必随 Java 270 秒的 SSE 总超时调大。web 容器内 nginx 的 135 秒读超时同理不会截断生成。计划页清单助手是普通同步请求、没有心跳，最坏约 120 秒（最多 4 次模型请求、每次 30 秒，见 `AssistantProperties`），也在两层读超时以内；调大助手超时或往返次数时要同步检查这两处。

#### nginx 运行在容器中

上面的示例假设 nginx 装在宿主机上。nginx 也跑在容器里（且不是 `--network host`）时，容器里的 `127.0.0.1` 指它自己，访问不到 web 容器，浏览器得到 502，nginx 错误日志中是 `connect() failed (111: Connection refused) while connecting to upstream`。这时把 nginx 容器接入本编排的网络，按服务名转发：

```bash
docker network connect omitless_default <nginx 容器名>
```

把示例中的 `proxy_pass` 换成（其余配置不变）：

```nginx
proxy_pass http://omitless-web:80;
```

在容器里检查并重新加载：

```bash
docker exec <nginx 容器名> nginx -t && docker exec <nginx 容器名> nginx -s reload
```

- nginx 只在加载配置时解析一次 `omitless-web`。更新发布重建了 web 容器后它的 IP 可能变化，出现 502 时重新加载一次 nginx 即可。
- `docker network connect` 在容器重启后保留，nginx 容器被重建后要重新执行；想长期固定时，在 nginx 所在的编排中把 `omitless_default` 声明为 `external` 网络并加入 nginx 服务。
- 这种方式不经过 web 容器在宿主机上的端口，`OMITLESS_WEB_BIND` 保持 `127.0.0.1` 即可，不要为了让 nginx 容器访问到而改成 `0.0.0.0`。

### Caddy

Caddy 的默认行为已经满足上面四条：自动申请并续期证书、HTTP 跳转 HTTPS，忽略客户端传来的 `X-Forwarded-For` 并用直连 IP 重写，响应是 SSE 时逐条立即转发，转发默认没有读超时。Caddyfile 只需要（端口与 `OMITLESS_WEB_PORT` 一致）：

```caddyfile
<你的域名> {
	reverse_proxy 127.0.0.1:8088
}
```

例如把它保存为 `/opt/caddy/Caddyfile` 后用 Docker 运行：

```bash
docker run -d --name caddy --restart unless-stopped --network host \
  -v /opt/caddy/Caddyfile:/etc/caddy/Caddyfile:ro \
  -v caddy_data:/data -v caddy_config:/config \
  caddy:2.11-alpine
```

- `--network host` 让 Caddy 直接监听宿主机的 80/443 并访问本机 8088 端口；默认的桥接网络里 `127.0.0.1` 指容器自己，访问不到 web 容器。
- 首次启动前域名须已解析到服务器，且 80、443 端口能从公网访问，否则证书签发失败；Caddy 会自动退避重试，原因见 `docker logs caddy`，修好后执行 `docker restart caddy` 可立即重试。
- 证书保存在 `caddy_data` 卷中。删除后要重新签发，而 Let's Encrypt 对同一域名每周最多签发 5 张。
- Caddy 直接面对访问者时不要配置 `trusted_proxies`。它只用于 Caddy 前面还有 CDN 等代理的情况，范围配错会让伪造的 `X-Forwarded-For` 传到后端。

## 5. 首次部署

```bash
# 1. 构建全部镜像
docker compose build

# 2. 启动全部服务
docker compose up -d

# 3. 查看状态，postgres、qdrant、omitless-agent、omitless 应为 healthy
docker compose ps
```

- 第 2 步中 Agent 等 Qdrant 健康后启动，先检查 DeepSeek 与和风天气凭据，再校验镜像内的知识卡，创建 `travel_compliance` 集合并导入。凭据缺失、知识卡有误或连不上 Qdrant 时拒绝启动，原因写在 `docker compose logs omitless-agent` 中，日志里的“知识库已重建”或“知识库已是最新”表示同步完成。
- Java 等待数据库和 Agent 健康后才启动，首次启动时由 Flyway 自动建表并导入城市数据；web 等待 Java 健康后启动。
- 国内服务器第 1 步拉取镜像或下载依赖很慢时，按[国内服务器构建加速](#国内服务器构建加速选填)配置镜像源。
- 启动完成后按第 7 节做冒烟检查。

## 6. 创建与管理账号

用户在页面上自助注册。需要直接创建账号、重置密码或禁用账号时，由管理员在数据库中操作。应用里没有管理员角色，这里创建的都是普通账号；用户目前不能自行修改密码，忘记密码时由管理员重置。

在数据库中创建的账号需要满足与注册接口相同的规则：

- 用户名 4–20 位，以字母开头，其余为字母、数字或 `_`，不区分大小写唯一（`LOWER(username)` 唯一索引）。登录接口按同一格式校验。
- 密码至少 8 个字符，不限字符组合，最多 72 个字节（按 UTF-8 计算，一个汉字占 3 个字节；BCrypt 只计算前 72 个字节）。
- 注册接口还会拒绝常见弱密码（名单见 `contracts/weak-passwords.txt`）、由不超过 4 个字符的片段重复组成的密码（如 `12121212`）、整体连续的字符（如 `12345678`）以及包含用户名的密码。下面的 SQL 只检查长度，这几项需要管理员自己把关。

### 进入 psql

```bash
docker compose exec postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB"'
```

首次使用时启用 pgcrypto 扩展（只需执行一次）：

```sql
CREATE EXTENSION IF NOT EXISTS pgcrypto;
```

### 创建账号

在 psql 中逐行执行。`\prompt` 交互读取用户名和密码，输入会显示在屏幕上，但不会写进 shell 历史；psql 历史中的 `INSERT` 只包含变量名，不包含明文密码。

```sql
\prompt '用户名: ' new_username
\prompt '初始密码: ' new_password
INSERT INTO app_user (id, username, password_hash)
SELECT (SELECT COALESCE(MAX(id), 0) + 1 FROM app_user WHERE id < 1000000000000),
       :'new_username',
       crypt(:'new_password', gen_salt('bf', 10))
WHERE :'new_username' ~ '^[A-Za-z][A-Za-z0-9_]{3,19}$'
  AND char_length(:'new_password') >= 8
  AND octet_length(:'new_password') <= 72;
\unset new_password
```

- 输出 `INSERT 0 1` 表示创建成功；`INSERT 0 0` 表示用户名或密码不符合规则；用户名已存在时会报唯一索引冲突。
- `app_user.id` 由 Java 端按雪花算法（19 位整数）生成，表结构不设自增默认值；这里在 `10^12` 以内顺序取号，不会与注册接口生成的 ID 冲突。
- `gen_salt('bf', 10)` 生成 `$2a$` 格式的 BCrypt 哈希，成本因子 10 与 Java 端 `BCryptPasswordEncoder` 的默认值相同，Java 可以直接校验。

### 重置密码

```sql
\prompt '用户名: ' target_username
\prompt '新密码: ' new_password
UPDATE app_user
SET password_hash = crypt(:'new_password', gen_salt('bf', 10)), update_time = CURRENT_TIMESTAMP
WHERE LOWER(username) = LOWER(:'target_username')
  AND deleted = 0
  AND char_length(:'new_password') >= 8
  AND octet_length(:'new_password') <= 72;
\unset new_password
```

### 禁用与启用账号

```sql
\prompt '用户名: ' target_username
UPDATE app_user SET enabled = FALSE, update_time = CURRENT_TIMESTAMP
WHERE LOWER(username) = LOWER(:'target_username') AND deleted = 0;
```

把 `FALSE` 改为 `TRUE` 即重新启用。禁用后该账号立即无法登录；已登录的浏览器在 JWT 过期前（默认 24 小时）仍可能调用计划相关接口。需要所有会话立即失效时更换 JWT 密钥，所有人都需要重新登录：在 `.env` 中设置了 `OMITLESS_JWT_SECRET` 的，改成新值后执行 `docker compose up -d omitless`；使用自动生成密钥的，删除密钥文件后重启 Java，启动时会生成新密钥：

```bash
docker compose exec omitless rm /app/data/jwt-secret
docker compose restart omitless
```

### 查看账号

```sql
SELECT id, username, enabled, create_time FROM app_user WHERE deleted = 0 ORDER BY id;
```

## 7. 冒烟检查

```bash
# 服务状态
docker compose ps

# Java 健康检查，应返回 {"status":"UP"}
docker compose exec omitless wget -qO- http://localhost:8080/actuator/health
```

检查静态资源的缓存头与压缩。用 GET 只取响应头，不要用 `curl -I`：nginx 不压缩 HEAD 请求的响应，看不到 `Content-Encoding`。

```bash
site=https://<你的域名>

# 入口页与前端路由：200，Cache-Control: no-cache
curl -s -o /dev/null -D - "$site/" | grep -iE '^(HTTP|cache-control)'
curl -s -o /dev/null -D - "$site/plans/abc" | grep -iE '^(HTTP|cache-control)'

# 带 hash 的构建产物：200，Cache-Control: public, max-age=31536000, immutable，Content-Encoding: gzip，Vary: Accept-Encoding
asset=$(curl -s "$site/" | grep -oE '/assets/index-[^"]+\.js' | head -n 1)
curl -s -o /dev/null -D - -H 'Accept-Encoding: gzip' "$site$asset" | grep -iE '^(HTTP|cache-control|content-encoding|vary)'

# 不存在的构建产物：404，不能是 200 + text/html
curl -s -o /dev/null -D - "$site/assets/not-exist.js" | grep -iE '^(HTTP|content-type)'
```

- 入口页不缓存、构建产物长期缓存，是为了发版后浏览器不会拿旧入口页去加载已经删除的旧文件而白屏。配置在 `omitless-web/nginx.conf`，反向代理原样转发这些响应头，不需要另外配置。
- 生成进度的 SSE（`text/event-stream`）不在压缩类型里，开启压缩不影响逐条推送。

然后在浏览器中打开 `https://<你的域名>`：

1. 注册一个账号，注册后应直接进入新建页，不需要再登录。
2. 生成一份航空出行计划，页面应依次经过五个阶段并显示天气卡片，完成后跳到计划页。
3. 在历史计划中能看到刚生成的计划。
4. 在计划页右侧的清单助手中输入“防晒的都不带了”，应出现待确认的修改提议；勾选后点“应用所选”，清单随之更新，被修改的物品来源显示为“已调整”。
5. 如需排查，按页面请求的 `requestId` 查看日志（见第 10 节）。

## 8. 更新发布

```bash
git pull
docker compose build
docker compose up -d
```

- `up -d` 只重建镜像或配置有变化的容器，并按依赖顺序启动：数据库与 Qdrant、Agent、Java、web。重建期间正在进行的生成会中断且不会保存，建议在使用较少的时段发布。
- 反向代理是容器内 nginx 且 web 容器被重建时，发布后重新加载一次 nginx，见[nginx 运行在容器中](#nginx-运行在容器中)。
- 提示词随 Agent 镜像发布，Agent 容器重建后生效。
- Java 启动时由 Flyway 自动执行新的数据库迁移。迁移只增不改，不会自动回滚：发布包含新迁移（`omitless-server/src/main/resources/db/migration/` 下有新文件）的版本前，先按第 10 节备份数据库。回退代码版本时，旧版本可能无法使用新结构，需要从备份恢复。
- 知识卡随 Agent 镜像发布，按上面的命令重建并启动即可，见第 9 节。

## 9. 更新知识库

知识卡在 `omitless-agent/knowledge/`。Agent 每次启动时用“知识卡文件内容 + 集合结构版本”计算语料指纹，和集合中记录的不一致就重建集合并导入，一致就跳过。所以新增或修改知识卡、更新复核日期之后，按第 8 节重建并启动 Agent 即可，不需要额外操作；只改代码时指纹不变，不会重建。集合结构版本变化时，升级后首次启动也会自动重建一次。

- 重建发生在 Agent 开始监听端口之前，当前语料只需几秒；这段时间和重建容器的其他时间一样，生成请求会失败。
- 知识卡校验不通过（缺字段、来源域名不在白名单、条目主题不在词表、`source_hash` 与条目正文不一致等）时 Agent 拒绝启动，旧容器在 `up -d` 替换前已停止，所以发布前先在本机跑一遍 `python -m pytest -q`，其中包含对全部知识卡的校验。
- 未生效或已失效的知识卡照常入库，由检索条件按日期排除，启动日志会列出这些卡片；复核逾期的卡片也只在日志中列出，不影响启动和检索。

## 10. 运维

### 查看日志

```bash
# 持续查看 Java 与 Agent 日志
docker compose logs -f omitless omitless-agent

# 按 requestId 查找一次请求的完整链路（Java 与 Agent 日志都在第 4 列带 [requestId]）
docker compose logs --no-color omitless omitless-agent | grep '<requestId>'
```

#### 生成链路日志排查

Java 和 Python 默认将应用 INFO 日志输出到控制台，格式统一为“东八区时间 级别 [服务名] [requestId] 位置 : 事件 key=value”，没有请求上下文的日志 requestId 写作 `-`。requestId 是前端为每个请求生成的 UUID（请求头 `X-Request-Id`，Java 响应头原样带回）；正常路径不输出请求正文、提示词、模型正文或凭据。Agent 不输出访问日志，健康检查不会刷屏。连不上 Agent、助手超时或限流这类预期内的失败只记一行原因，原因不明的失败保留异常消息和完整堆栈，可能含模型返回的片段。

先在两个服务的控制台中搜索同一 `requestId`，依次检查限流原因、Python 阶段开始/结束，以及 Java 的保存结果和最终状态。天气与检索并行执行，不能把所有阶段耗时相加当作总耗时。若已有控制台采集文件，可用 PowerShell：

```powershell
Select-String -LiteralPath java-console.log, agent-console.log -SimpleMatch '00000000-0000-0000-0000-000000000001'
```

```text
2026-11-11T10:24:13.880+08:00  INFO [omitless] [00000000-0000-0000-0000-000000000001] [generation-worker-1] c.y.o.g.s.impl.GenerationServiceImpl : 计划已保存 planId=123 itemCount=18
2026-11-11T10:24:13.884+08:00  INFO [omitless] [00000000-0000-0000-0000-000000000001] [generation-worker-1] c.y.o.g.s.impl.GenerationServiceImpl : 生成任务结束 userId=7 status=SUCCEEDED errorCode=- planId=123 durationMs=48211
```

`计划已保存` 表示数据库事务已提交，之后才向浏览器发送 `result`。每次生成以一行 `生成任务结束` 收尾，`status` 与 `generation_attempt` 表一致：`SUCCEEDED`、`FAILED`（`errorCode` 为 Agent 错误码或 `TIMEOUT`、`AGENT_FAILED`、`AGENT_EOF`、`SAVE_FAILED`）、`CANCELLED`、`AGENT_UNAVAILABLE`。限流的 `reason` 区分 `USER_CONCURRENCY`、`GLOBAL_CONCURRENCY`、`USER_DAILY` 和 `GLOBAL_DAILY`。登录与注册被限流时分别记一行 `登录被限流`（用户名只保留首尾字符）和 `注册被限流`（带客户端 IP），频繁出现说明有人在撞库或批量注册。Agent 出现 `内部令牌校验失败` 时，先核对两个服务的 `OMITLESS_INTERNAL_SERVICE_TOKEN` 是否一致。

清单助手的日志同样带 `[requestId]`（取自请求体，与 `assistant_turn` 表一致），每轮以一行 `助手对话结束`（提议数、工具调用与被拒次数、tokens、耗时）或 `助手对话失败` 收尾，`status` 与 `assistant_turn` 表一致：`SUCCEEDED`、`FAILED`（`errorCode` 为 `MODEL_ERROR`、`RATE_LIMITED` 或 `TOOL_ROUNDS_EXCEEDED`）、`TIMEOUT`；失败时该会话的记忆被清空，用户重新描述需求即可继续。`RATE_LIMITED` 表示模型服务返回 429，生成与助手共用同一个 Key，频繁出现时先确认模型服务的每分钟请求额度。

服务不自动创建日志文件，控制台保存与集中采集由运行环境负责；容器部署时用 `docker compose logs` 查看，编排已为每个容器限制日志大小。

### 备份与恢复数据库

备份文件包含用户数据，建议放在仓库目录之外并限制权限，定期复制到服务器以外的位置：

```bash
mkdir -p ~/omitless-backups && chmod 700 ~/omitless-backups
docker compose exec -T postgres \
  sh -c 'pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Fc' \
  > ~/omitless-backups/omitless-$(date +%Y%m%d%H%M).dump
```

恢复前停止 Java，避免恢复过程中有写入：

```bash
docker compose stop omitless
docker compose exec -T postgres \
  sh -c 'pg_restore -U "$POSTGRES_USER" -d "$POSTGRES_DB" --clean --if-exists' \
  < ~/omitless-backups/<备份文件>.dump
docker compose start omitless
```

### 数据卷

| 数据卷 | 内容 | 丢失后 |
| --- | --- | --- |
| `omitless_omitless-postgres-data` | 用户、计划、清单、生成尝试与助手对话记录 | 只能从备份恢复，必须定期备份 |
| `omitless_omitless-qdrant-storage` | Qdrant 存储，知识库规则条目 | 重启 Agent 即自动重建 |
| `omitless_omitless-server-data` | 自动生成的 JWT 密钥 | 重启 Java 生成新密钥，所有人需要重新登录 |

`docker compose down` 会保留数据卷；加上 `-v` 会删除包括数据库在内的全部数据卷，没有备份时不要使用。

### 限流参数

只给少数人使用时，可以按 DeepSeek 预算调低额度，例如：

```dotenv
OMITLESS_USER_DAILY_GENERATION_LIMIT=5
OMITLESS_GLOBAL_DAILY_GENERATION_LIMIT=50
```

以上只是示例，具体数值由管理员决定。修改后执行 `docker compose up -d omitless` 生效。

- 用户日限额和全站日限额按 `generation_attempt` 表中北京时间当天的生成尝试计数：请求发往 Agent 前登记，失败和取消也计入，只有连不上 Agent 的不计入，重启不会清零。登录失败计数保存在 Java 进程内存中，重启 Java 后清零。
- 生成与清单助手的并发槽位也保存在 Java 进程内存中，所以只支持单实例部署；部署多个 Java 实例时各实例各算各的，并发上限会失效。
- 查看当天的生成尝试：`SELECT status, error_code, COUNT(*) FROM generation_attempt WHERE create_time >= date_trunc('day', now() AT TIME ZONE 'Asia/Shanghai') AT TIME ZONE 'Asia/Shanghai' GROUP BY 1, 2;`
- 计划页清单助手的额度按 `assistant_turn` 表单独统计（`OMITLESS_ASSISTANT_USER_DAILY_LIMIT`、`OMITLESS_ASSISTANT_GLOBAL_DAILY_LIMIT`），每轮对话调用模型前登记，失败与超时也计入。查看当天的助手用量与 tokens：`SELECT status, error_code, COUNT(*), SUM(input_tokens), SUM(output_tokens) FROM assistant_turn WHERE create_time >= date_trunc('day', now() AT TIME ZONE 'Asia/Shanghai') AT TIME ZONE 'Asia/Shanghai' GROUP BY 1, 2;`
- 清单助手默认启用，`OMITLESS_ASSISTANT_ENABLED=false` 时关闭（接口返回“助手未启用”），其余功能不受影响；启用时 `OMITLESS_LLM_API_KEY` 为空 Java 拒绝启动，不会静默关闭。Agent 同样需要这把 Key，所以正常部署下两者一起启用。
