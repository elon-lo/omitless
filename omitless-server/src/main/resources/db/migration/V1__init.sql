-- 初始化数据库结构：用户、行李计划、清单项、生成尝试、清单助手对话、国内城市
-- 业务表主键由应用按雪花算法生成（MyBatis-Plus ASSIGN_ID），geo_city 为静态城市数据保持自增
-- 不建物理外键，表间关联与归属由应用服务层校验；枚举取值（交通方式除外）不在 DDL 中硬编码

CREATE TABLE app_user (
    id BIGINT PRIMARY KEY,
    username VARCHAR(32) NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    deleted SMALLINT NOT NULL DEFAULT 0,
    create_time TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- 用户名小写唯一索引保持全局唯一（不加 WHERE deleted = 0），永久禁止已逻辑删除的用户名被复用以防冒充
CREATE UNIQUE INDEX uk_app_user_username_lower ON app_user (LOWER(username));
COMMENT ON INDEX uk_app_user_username_lower IS '用户名小写全局唯一，包含已逻辑删除账号，永久禁止复用用户名以防冒充';

CREATE TABLE packing_plan (
    id BIGINT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    departure_location_id VARCHAR(16) NOT NULL,
    departure_city_name VARCHAR(64) NOT NULL,
    destination_location_id VARCHAR(16) NOT NULL,
    destination_city_name VARCHAR(64) NOT NULL,
    trip_purpose VARCHAR(16) NOT NULL DEFAULT 'TOURISM',
    adult_count SMALLINT NOT NULL,
    child_count SMALLINT NOT NULL,
    infant_count SMALLINT NOT NULL DEFAULT 0,
    elderly_count SMALLINT NOT NULL,
    activity_tags JSONB NOT NULL DEFAULT '[]'::JSONB,
    special_needs JSONB NOT NULL DEFAULT '[]'::JSONB,
    accommodation VARCHAR(16),
    note VARCHAR(200),
    start_date DATE NOT NULL,
    travel_days SMALLINT NOT NULL,
    transportation VARCHAR(16) NOT NULL,
    airline VARCHAR(16),
    baggage_mode VARCHAR(16),
    weather JSONB,
    compliance_notices JSONB NOT NULL DEFAULT '[]'::JSONB,
    packing_tips JSONB NOT NULL DEFAULT '[]'::JSONB,
    sources JSONB NOT NULL DEFAULT '[]'::JSONB,
    degradation_codes JSONB NOT NULL DEFAULT '[]'::JSONB,
    generation_meta JSONB NOT NULL DEFAULT '{}'::JSONB,
    deleted SMALLINT NOT NULL DEFAULT 0,
    create_time TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_packing_plan_transportation CHECK (transportation IN ('AIR', 'TRAIN', 'CAR')),
    -- 婴儿计入出行总人数，但不能作为唯一同行人
    CONSTRAINT ck_packing_plan_travelers CHECK (
        adult_count >= 0 AND child_count >= 0 AND infant_count >= 0 AND elderly_count >= 0
        AND adult_count + child_count + infant_count + elderly_count BETWEEN 1 AND 20
        AND adult_count + elderly_count >= 1
    ),
    CONSTRAINT ck_packing_plan_travel_days CHECK (travel_days BETWEEN 1 AND 30)
);

COMMENT ON COLUMN packing_plan.departure_location_id IS '出发城市的和风城市标识, 对应 geo_city.location_id';
COMMENT ON COLUMN packing_plan.destination_location_id IS '目的地城市的和风城市标识, 对应 geo_city.location_id';
COMMENT ON COLUMN packing_plan.trip_purpose IS '出行目的, TripPurpose 枚举名';
COMMENT ON COLUMN packing_plan.infant_count IS '婴儿人数, 婴儿指未满 2 周岁';
COMMENT ON COLUMN packing_plan.accommodation IS '住宿条件, Accommodation 枚举名, 可为空';
COMMENT ON COLUMN packing_plan.baggage_mode IS '行李方式, BaggageMode 枚举名, 仅航空出行可填';

-- 历史分页按 user_id 过滤未删除计划，并按创建时间与主键倒序排列，补齐 id DESC 防止同时间戳翻页漂移
CREATE INDEX idx_packing_plan_user_create_time
    ON packing_plan (user_id, create_time DESC, id DESC)
    WHERE deleted = 0;

CREATE TABLE packing_item (
    id BIGINT PRIMARY KEY,
    plan_id BIGINT NOT NULL,
    section VARCHAR(32) NOT NULL,
    name VARCHAR(80) NOT NULL,
    category VARCHAR(32) NOT NULL DEFAULT 'OTHER',
    quantity SMALLINT NOT NULL,
    audience JSONB NOT NULL,
    recommendation_note VARCHAR(600),
    state VARCHAR(16) NOT NULL DEFAULT 'TO_PACK',
    origin VARCHAR(16) NOT NULL,
    citations JSONB NOT NULL DEFAULT '[]'::JSONB,
    sort_order INTEGER NOT NULL,
    deleted SMALLINT NOT NULL DEFAULT 0,
    create_time TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_packing_item_section CHECK (section IN ('ESSENTIAL_CARRY', 'WEARABLE', 'IN_LUGGAGE')),
    CONSTRAINT ck_packing_item_quantity CHECK (quantity BETWEEN 1 AND 99),
    CONSTRAINT ck_packing_item_state CHECK (state IN ('TO_PACK', 'PACKED', 'SKIPPED')),
    CONSTRAINT ck_packing_item_origin CHECK (origin IN ('AI', 'USER', 'USER_EDITED'))
);

COMMENT ON COLUMN packing_item.category IS '物品类别, ItemCategory 枚举名, 前端按类别配图标, OTHER 表示无法归类';
COMMENT ON COLUMN packing_item.audience IS '适用人群, ItemAudience 枚举名数组, 只含 ALL 或成人、儿童、婴儿、老人的组合';
COMMENT ON COLUMN packing_item.recommendation_note IS '推荐说明';

-- 覆盖 state 列与未删除条件，详情排序与历史页进度汇总均可直接走索引，历史汇总实现零回表
CREATE INDEX idx_packing_item_plan_order
    ON packing_item (plan_id, sort_order, id)
    INCLUDE (state)
    WHERE deleted = 0;

-- 每次发往 Agent 的生成请求记一行，每日额度按这张表统计，失败和取消同样计入
CREATE TABLE generation_attempt (
    id BIGINT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    request_id VARCHAR(36) NOT NULL,
    status VARCHAR(32) NOT NULL,
    error_code VARCHAR(64),
    plan_id BIGINT,
    finish_time TIMESTAMPTZ,
    deleted SMALLINT NOT NULL DEFAULT 0,
    create_time TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_generation_attempt_request_id UNIQUE (request_id)
);

COMMENT ON TABLE generation_attempt IS '生成尝试记录, 每日生成额度按此表统计';
COMMENT ON COLUMN generation_attempt.request_id IS '前端生成的请求 UUID';
COMMENT ON COLUMN generation_attempt.status IS '尝试状态, GenerationAttemptStatus 枚举名, AGENT_UNAVAILABLE 不计入额度';
COMMENT ON COLUMN generation_attempt.error_code IS '失败原因, Agent 错误码或 Java 侧的 TIMEOUT、SAVE_FAILED 等';
COMMENT ON COLUMN generation_attempt.plan_id IS '成功时保存的计划 ID';
COMMENT ON COLUMN generation_attempt.create_time IS '开始时间';
COMMENT ON COLUMN generation_attempt.finish_time IS '结束时间, 进行中为空';

-- 每日生成额度按北京时间当天起统计未删除记录并排除 AGENT_UNAVAILABLE，INCLUDE (status) 支持直接走 Index-Only Scan
CREATE INDEX idx_generation_attempt_user_create_time
    ON generation_attempt (user_id, create_time)
    INCLUDE (status)
    WHERE deleted = 0;

CREATE INDEX idx_generation_attempt_create_time
    ON generation_attempt (create_time)
    INCLUDE (status)
    WHERE deleted = 0;

-- 一次成功尝试只对应一份计划，非空时唯一并支持按 plan_id 排查生成记录
CREATE UNIQUE INDEX uk_generation_attempt_plan_id
    ON generation_attempt (plan_id)
    WHERE plan_id IS NOT NULL;

-- 计划页清单助手每轮对话记一行，助手每日额度按这张表统计，失败和超时同样计入
CREATE TABLE assistant_turn (
    id BIGINT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    plan_id BIGINT NOT NULL,
    request_id VARCHAR(36) NOT NULL,
    status VARCHAR(32) NOT NULL,
    error_code VARCHAR(64),
    proposal_count INTEGER,
    tool_call_count INTEGER,
    rejected_tool_call_count INTEGER,
    input_tokens INTEGER,
    output_tokens INTEGER,
    duration_ms BIGINT,
    finish_time TIMESTAMPTZ,
    deleted SMALLINT NOT NULL DEFAULT 0,
    create_time TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_assistant_turn_request_id UNIQUE (request_id)
);

COMMENT ON TABLE assistant_turn IS '清单助手对话记录, 助手每日额度按此表统计';
COMMENT ON COLUMN assistant_turn.request_id IS '前端生成的请求 UUID';
COMMENT ON COLUMN assistant_turn.status IS '本轮状态, AssistantTurnStatus 枚举名';
COMMENT ON COLUMN assistant_turn.error_code IS '失败原因, 如 MODEL_ERROR、TOOL_ROUNDS_EXCEEDED';
COMMENT ON COLUMN assistant_turn.proposal_count IS '本轮采纳的提议数, 未成功时为空';
COMMENT ON COLUMN assistant_turn.tool_call_count IS '本轮工具调用次数, 未成功时为空';
COMMENT ON COLUMN assistant_turn.rejected_tool_call_count IS '被拒的工具调用次数, 含参数解析失败与服务端校验不通过';
COMMENT ON COLUMN assistant_turn.input_tokens IS '本轮全部模型调用的输入 tokens 合计, 未成功时为空';
COMMENT ON COLUMN assistant_turn.output_tokens IS '本轮全部模型调用的输出 tokens 合计, 未成功时为空';
COMMENT ON COLUMN assistant_turn.duration_ms IS '模型调用耗时, 单位毫秒';
COMMENT ON COLUMN assistant_turn.create_time IS '开始时间';
COMMENT ON COLUMN assistant_turn.finish_time IS '结束时间, 进行中为空';

CREATE INDEX idx_assistant_turn_user_create_time
    ON assistant_turn (user_id, create_time)
    WHERE deleted = 0;

CREATE INDEX idx_assistant_turn_create_time
    ON assistant_turn (create_time)
    WHERE deleted = 0;

-- 支持按 plan_id 排查某份计划的助手对话记录
CREATE INDEX idx_assistant_turn_plan_id
    ON assistant_turn (plan_id)
    WHERE deleted = 0;

-- 国内静态城市列表，数据由 V2__geo_city.sql 导入；搜索由前端拿到全量列表后本地完成，无需额外二级索引
CREATE TABLE geo_city (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    ad_code VARCHAR(16) NOT NULL,
    location_id VARCHAR(16) NOT NULL,
    name_zh VARCHAR(64) NOT NULL,
    name_en VARCHAR(64) NOT NULL,
    province_name VARCHAR(64) NOT NULL,
    prefecture_name VARCHAR(64) NOT NULL,
    latitude NUMERIC(8, 4) NOT NULL,
    longitude NUMERIC(8, 4) NOT NULL,
    timezone VARCHAR(32) NOT NULL DEFAULT 'Asia/Shanghai',
    deleted SMALLINT NOT NULL DEFAULT 0,
    create_time TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- 城市解析按 location_id 唯一定位（部分地区 ad_code 重复，不唯一），收口为未删除记录唯一
CREATE UNIQUE INDEX uk_geo_city_location_id
    ON geo_city (location_id)
    WHERE deleted = 0;
