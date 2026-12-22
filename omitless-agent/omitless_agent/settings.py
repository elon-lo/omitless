"""Centralized process settings loaded from environment variables and the repository .env file

Credentials only ever live in this module's fields; no secret has a usable code default
Real environment variables take priority over the repository-root .env file, which the
Java processes never read
"""

from __future__ import annotations

import json
from pathlib import Path
from typing import Annotated, Any

from pydantic import Field, field_validator
from pydantic_settings import BaseSettings, NoDecode, SettingsConfigDict

PROJECT_ROOT = Path(__file__).resolve().parents[2]
# 默认接 DeepSeek，显式关闭思考，不依赖端点的默认值；部分兼容端点默认开启思考
# 换厂商时按其文档改写，如通义千问 {"enable_thinking": false}，不需要时填 {}
DEFAULT_LLM_EXTRA_BODY = {"thinking": {"type": "disabled"}}


class Settings(BaseSettings):
    """All environment-provided configuration for the Agent process"""

    model_config = SettingsConfigDict(
        env_file=PROJECT_ROOT / ".env",
        env_file_encoding="utf-8",
        case_sensitive=False,
        populate_by_name=True,
        extra="ignore",
    )

    # Internal service
    internal_service_token: str = Field("", validation_alias="OMITLESS_INTERNAL_SERVICE_TOKEN")

    # Any OpenAI-compatible chat completions endpoint in JSON mode; LangSmith tracing reads its
    # own LANGSMITH_TRACING and LANGSMITH_API_KEY from the process environment
    llm_base_url: str = Field("https://api.deepseek.com", validation_alias="OMITLESS_LLM_BASE_URL")
    llm_api_key: str = Field("", validation_alias="OMITLESS_LLM_API_KEY")
    llm_model: str = Field("deepseek-flash", validation_alias="OMITLESS_LLM_MODEL")
    # 合并进请求体的厂商专有参数（JSON 对象），留空时用 DEFAULT_LLM_EXTRA_BODY，填 {} 不附加任何参数
    # 生成评测中 DeepSeek 关闭思考时质量指标不变，输出 tokens 约为 40%，耗时约为三分之一
    llm_extra_body: Annotated[dict[str, Any], NoDecode] = Field(
        default_factory=lambda: dict(DEFAULT_LLM_EXTRA_BODY),
        validation_alias="OMITLESS_LLM_EXTRA_BODY",
    )
    # 关闭思考时评测最长输出 5,505 tokens，留出余量；开启思考时思考过程也计入输出，
    # 需调到 32000 左右；被截断时直接失败，不进入修复
    llm_max_tokens: int = Field(8192, validation_alias="OMITLESS_LLM_MAX_TOKENS")
    # 单次调用总时长上限（秒）；生成与修复最多两次，
    # 须落在 Java SSE 超时预算内，见 GenerationProperties
    llm_timeout: int = Field(50, validation_alias="OMITLESS_LLM_TIMEOUT")

    # QWeather; JWT (project ID, key ID and Ed25519 private key) takes precedence over API KEY,
    # one of the two is required at startup, and API failures only degrade weather
    qweather_api_host: str = Field("", validation_alias="OMITLESS_QWEATHER_API_HOST")
    qweather_project_id: str = Field("", validation_alias="OMITLESS_QWEATHER_PROJECT_ID")
    qweather_key_id: str = Field("", validation_alias="OMITLESS_QWEATHER_KEY_ID")
    qweather_private_key: str = Field("", validation_alias="OMITLESS_QWEATHER_PRIVATE_KEY")
    qweather_private_key_file: str = Field(
        "", validation_alias="OMITLESS_QWEATHER_PRIVATE_KEY_FILE"
    )
    qweather_api_key: str = Field("", validation_alias="OMITLESS_QWEATHER_API_KEY")
    qweather_request_timeout_seconds: float = Field(
        4.0, validation_alias="OMITLESS_QWEATHER_REQUEST_TIMEOUT_SECONDS"
    )

    # Rule knowledge; the collection stores payloads only and requests select entries by
    # payload filters, so no embedding model is involved
    qdrant_url: str = "http://localhost:6333"

    @field_validator("llm_extra_body", mode="before")
    @classmethod
    def _parse_extra_body(cls, value: Any) -> Any:
        """Parse the JSON object from the environment; a blank value falls back to the default"""
        if isinstance(value, str):
            return json.loads(value) if value.strip() else dict(DEFAULT_LLM_EXTRA_BODY)
        return value


def load_settings() -> Settings:
    """Build a fresh Settings instance from current environment and .env file

    Returns:
        Parsed Settings. Deliberately not cached so tests can monkeypatch
        environment variables between constructions
    """
    return Settings()
