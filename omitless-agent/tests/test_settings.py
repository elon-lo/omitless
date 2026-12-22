import pytest
from pydantic import ValidationError

from omitless_agent.api import build_default_agent, create_app
from omitless_agent.retrieval.search import QdrantRetriever
from omitless_agent.settings import Settings, load_settings
from omitless_agent.weather import QWeatherClient

CREDENTIALS = {
    "llm_api_key": "sk-test",
    "qweather_api_host": "https://example.qweatherapi.com",
    "qweather_project_id": "project",
    "qweather_key_id": "key",
    "qweather_private_key": "private-key",
    "qweather_private_key_file": "",
    "qweather_api_key": "",
}


def configured(**overrides):
    """Settings with every required credential, ignoring the repository .env file"""
    return Settings(
        _env_file=None, **{"internal_service_token": "token", **CREDENTIALS, **overrides},
    )


def test_env_variables_map_to_settings(monkeypatch):
    monkeypatch.setenv("OMITLESS_LLM_API_KEY", "sk-test")
    monkeypatch.setenv("OMITLESS_LLM_EXTRA_BODY", '{"enable_thinking": false}')
    monkeypatch.setenv("OMITLESS_LLM_TIMEOUT", "90")

    settings = load_settings()

    assert settings.llm_api_key == "sk-test"
    assert settings.llm_extra_body == {"enable_thinking": False}
    assert settings.llm_timeout == 90
    assert isinstance(settings.llm_timeout, int)


def test_llm_defaults_fit_the_generation_budget_and_longest_plan(monkeypatch):
    for name in ("OMITLESS_LLM_TIMEOUT", "OMITLESS_LLM_MAX_TOKENS", "OMITLESS_LLM_EXTRA_BODY"):
        monkeypatch.delenv(name, raising=False)
    settings = Settings(_env_file=None)
    assert settings.llm_timeout == 50
    assert settings.llm_max_tokens == 8192
    assert settings.llm_extra_body == {"thinking": {"type": "disabled"}}


@pytest.mark.parametrize(("value", "expected"), [
    ("", {"thinking": {"type": "disabled"}}),
    ("{}", {}),
])
def test_blank_extra_body_falls_back_to_default_and_empty_object_sends_nothing(
    monkeypatch, value, expected,
):
    monkeypatch.setenv("OMITLESS_LLM_EXTRA_BODY", value)
    assert Settings(_env_file=None).llm_extra_body == expected


@pytest.mark.parametrize("value", ["not json", "[]"])
def test_extra_body_must_be_a_json_object(monkeypatch, value):
    monkeypatch.setenv("OMITLESS_LLM_EXTRA_BODY", value)
    with pytest.raises(ValidationError):
        Settings(_env_file=None)


def test_repository_env_file_entries_are_tolerated():
    # The shared repository .env also carries Java-side variables (JWT, PostgreSQL);
    # Settings must ignore unrelated entries instead of failing validation
    settings = load_settings()
    assert isinstance(settings.llm_max_tokens, int)
    assert isinstance(settings.llm_timeout, int)
    assert settings.qdrant_url


def test_private_key_file_overrides_inline_key(tmp_path, monkeypatch):
    key_file = tmp_path / "qweather.pem"
    key_file.write_text("file-key", encoding="utf-8")
    monkeypatch.setenv("OMITLESS_QWEATHER_PRIVATE_KEY", "inline-key")
    monkeypatch.setenv("OMITLESS_QWEATHER_PRIVATE_KEY_FILE", str(key_file))

    client = QWeatherClient()

    assert client.private_key == "file-key"


def test_default_agent_uses_production_providers():
    agent = build_default_agent(configured())

    assert isinstance(agent.context.weather, QWeatherClient)
    assert isinstance(agent.context.retriever, QdrantRetriever)


def test_default_agent_requires_llm_key():
    with pytest.raises(RuntimeError, match="OMITLESS_LLM_API_KEY"):
        build_default_agent(configured(llm_api_key=""))


def test_default_agent_requires_the_qweather_api_host():
    with pytest.raises(RuntimeError, match="OMITLESS_QWEATHER_API_HOST"):
        build_default_agent(configured(qweather_api_host=""))


@pytest.mark.parametrize(("field", "variable"), [
    ("qweather_project_id", "OMITLESS_QWEATHER_PROJECT_ID"),
    ("qweather_key_id", "OMITLESS_QWEATHER_KEY_ID"),
    ("qweather_private_key", "OMITLESS_QWEATHER_PRIVATE_KEY_FILE"),
])
def test_default_agent_without_api_key_requires_every_jwt_credential(field, variable):
    with pytest.raises(RuntimeError, match=f"{variable}.*OMITLESS_QWEATHER_API_KEY"):
        build_default_agent(configured(**{field: ""}))


def test_default_agent_falls_back_to_the_api_key_when_jwt_is_incomplete():
    agent = build_default_agent(configured(qweather_private_key="", qweather_api_key="api-key"))

    assert agent.context.weather.auth_mode == "API_KEY"


def test_missing_qweather_private_key_file_is_reported(tmp_path):
    settings = configured(
        qweather_private_key="", qweather_private_key_file=str(tmp_path / "missing.key"),
    )

    with pytest.raises(RuntimeError, match="OMITLESS_QWEATHER_PRIVATE_KEY_FILE"):
        build_default_agent(settings)


def test_create_app_requires_service_token():
    with pytest.raises(RuntimeError, match="OMITLESS_INTERNAL_SERVICE_TOKEN"):
        create_app(settings=configured(internal_service_token=""))


def test_create_app_authenticates_service_token(monkeypatch):
    for name, value in {
        "OMITLESS_INTERNAL_SERVICE_TOKEN": "token",
        "OMITLESS_LLM_API_KEY": "sk-test",
        "OMITLESS_QWEATHER_API_HOST": "https://example.qweatherapi.com",
        "OMITLESS_QWEATHER_PROJECT_ID": "project",
        "OMITLESS_QWEATHER_KEY_ID": "key",
        "OMITLESS_QWEATHER_PRIVATE_KEY": "private-key",
        # Keep the client off whatever Qdrant the repository .env points at
        "QDRANT_URL": "http://localhost:6333",
    }.items():
        monkeypatch.setenv(name, value)
    app = create_app()
    assert app.state.service_token == "token"
