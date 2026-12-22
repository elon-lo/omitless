from datetime import date, timedelta

import httpx
import jwt
import pytest
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric import ed25519

from fake_providers import FakeGenerator, FakeRetriever
from omitless_agent import weather
from omitless_agent.agent import RecommendationAgent
from omitless_agent.models import AgentRequest, CityInfo
from omitless_agent.settings import Settings
from omitless_agent.weather import QWeatherClient

START = date.today() + timedelta(days=1)
DAILY_PATH = "/weather/v1/daily/18.25/109.51"
ALERTS_PATH = "/weatheralert/v1/current/18.25/109.51"


def _private_key() -> str:
    return ed25519.Ed25519PrivateKey.generate().private_bytes(
        encoding=serialization.Encoding.PEM,
        format=serialization.PrivateFormat.PKCS8,
        encryption_algorithm=serialization.NoEncryption(),
    ).decode("utf-8")


def _jwt_settings(**overrides) -> Settings:
    values = {
        "qweather_api_host": "https://example.com",
        "qweather_project_id": "project",
        "qweather_key_id": "key",
        "qweather_private_key": _private_key(),
        "qweather_private_key_file": "",
        "qweather_api_key": "",
    }
    return Settings(_env_file=None, **{**values, **overrides})


def _api_key_settings() -> Settings:
    return _jwt_settings(
        qweather_project_id="", qweather_key_id="", qweather_private_key="",
        qweather_api_key="api-key",
    )


def _request(travel_days: int = 2, transportation: str = "CAR") -> AgentRequest:
    return AgentRequest(
        requestId="00000000-0000-0000-0000-000000000101",
        departureCity=CityInfo(code="110000", name="北京", location_id="101010100"),
        destinationCity=CityInfo(code="460200", name="三亚", location_id="101310201"),
        destinationLatitude=18.2533,
        destinationLongitude=109.5083,
        tripPurpose="TOURISM",
        adultCount=1, childCount=0, infantCount=0, elderlyCount=0,
        startDate=START.isoformat(),
        travelDays=travel_days,
        transportation=transportation,
    )


def _at(day: date, clock: str = "00:00") -> str:
    return f"{day.isoformat()}T{clock}:00+08:00"


def _day(day: date, amount=0.5, chance=0.4) -> dict:
    return {
        "forecastStartTime": _at(day),
        "forecastEndTime": _at(day + timedelta(days=1)),
        "temperatureMin": {"value": -2.5}, "temperatureMax": {"value": 8},
        "uvIndexMax": 6,
        "daytime": {
            "condition": {"text": "小雨"},
            "precipitation": {"amount": {"value": amount}, "probability": chance},
        },
        "nighttime": {"condition": {"text": "晴间多云"}},
    }


def _alert(alert_id: str, start: str | None, end: str | None, **extra) -> dict:
    return {
        "id": alert_id, "headline": f"{alert_id}大风蓝色预警", "severity": "minor",
        "color": {"code": "blue"}, "effectiveTime": start, "expireTime": end,
        "description": "请注意防风", **extra,
    }


def _client(settings: Settings, routes: dict, seen: list | None = None) -> QWeatherClient:
    def handler(request: httpx.Request) -> httpx.Response:
        if seen is not None:
            seen.append(request)
        route = routes[request.url.path]
        return route if isinstance(route, httpx.Response) else httpx.Response(200, json=route)

    http = httpx.AsyncClient(
        transport=httpx.MockTransport(handler), base_url=settings.qweather_api_host,
    )
    return QWeatherClient(client=http, settings=settings)


ROUTES = {
    DAILY_PATH: {"days": [_day(START), _day(START + timedelta(days=1))]},
    ALERTS_PATH: {"metadata": {"zeroResult": True}},
}


@pytest.mark.asyncio
async def test_jwt_credentials_sign_a_bearer_token_even_when_an_api_key_is_set():
    seen = []
    client = _client(_jwt_settings(qweather_api_key="api-key"), ROUTES, seen)
    await client.fetch(_request())
    assert client.auth_mode == "JWT"
    assert {request.url.path for request in seen} == {DAILY_PATH, ALERTS_PATH}
    for request in seen:
        assert "X-QW-Api-Key" not in request.headers
        token = request.headers["Authorization"].removeprefix("Bearer ")
        assert jwt.get_unverified_header(token)["kid"] == "key"
        assert jwt.decode(token, options={"verify_signature": False})["sub"] == "project"


@pytest.mark.asyncio
async def test_api_key_is_sent_in_its_header_when_jwt_is_incomplete():
    seen = []
    client = _client(_api_key_settings(), ROUTES, seen)
    await client.fetch(_request())
    assert client.auth_mode == "API_KEY"
    assert all(request.headers["X-QW-Api-Key"] == "api-key" for request in seen)
    assert all("Authorization" not in request.headers for request in seen)


@pytest.mark.asyncio
async def test_both_endpoints_share_the_rounded_coordinates_and_query():
    seen = []
    await _client(_jwt_settings(), ROUTES, seen).fetch(_request())
    params = {request.url.path: dict(request.url.params) for request in seen}
    assert params[DAILY_PATH] == {"days": "10", "localTime": "true", "lang": "zh"}
    assert params[ALERTS_PATH] == {"localTime": "true", "lang": "zh"}


@pytest.mark.asyncio
async def test_daily_keeps_only_trip_days_and_flattens_periods():
    routes = {**ROUTES, DAILY_PATH: {"days": [
        _day(START - timedelta(days=1)), _day(START, amount=0, chance=0),
    ]}}
    context = await _client(_jwt_settings(), routes).fetch(_request(travel_days=3))
    assert context.daily.status == "SUCCESS"
    [day] = context.daily.data
    assert day.date == START
    assert (day.condition_day, day.condition_night) == ("小雨", "晴间多云")
    assert (day.temp_min, day.temp_max, day.uv_index_max) == (-2.5, 8, 6)
    # 预报为 0 的降水必须保留，不能当成缺失
    assert (day.precipitation_mm, day.precipitation_probability) == (0, 0)


@pytest.mark.asyncio
async def test_trip_beyond_the_forecast_range_succeeds_with_no_days():
    routes = {**ROUTES, DAILY_PATH: {"days": [_day(START - timedelta(days=3))]}}
    context = await _client(_jwt_settings(), routes).fetch(_request())
    assert (context.daily.status, context.daily.data) == ("SUCCESS", [])


@pytest.mark.asyncio
async def test_alerts_drop_cancelled_superseded_and_non_overlapping_alerts():
    trip_end = START + timedelta(days=2)
    routes = {**ROUTES, ALERTS_PATH: {"alerts": [
        _alert("overlap", _at(START, "08:00"), _at(START, "20:00")),
        _alert("old", _at(START, "06:00"), _at(START, "18:00")),
        _alert("update", _at(START, "06:00"), _at(START, "18:00"),
               messageType={"code": "update", "supersedes": ["old"]}),
        _alert("cancel", _at(START), _at(START, "12:00"),
               messageType={"code": "cancel", "supersedes": ["update"]}),
        _alert("before", _at(START - timedelta(days=1)), _at(START)),
        _alert("after", _at(trip_end), _at(trip_end, "12:00")),
        _alert("untimed", None, None),
    ]}}
    context = await _client(_jwt_settings(), routes).fetch(_request(travel_days=2))
    assert context.alerts.status == "SUCCESS"
    assert [alert.id for alert in context.alerts.data] == ["overlap", "untimed"]
    first = context.alerts.data[0]
    assert (first.title, first.severity, first.color) == ("overlap大风蓝色预警", "minor", "blue")


@pytest.mark.parametrize("failing,working", [(ALERTS_PATH, "daily"), (DAILY_PATH, "alerts")])
@pytest.mark.asyncio
async def test_one_failed_endpoint_leaves_the_other_available(failing, working):
    routes = {**ROUTES, failing: httpx.Response(503)}
    context = await _client(_jwt_settings(), routes).fetch(_request())
    failed = "alerts" if working == "daily" else "daily"
    assert getattr(context, working).status == "SUCCESS"
    assert (getattr(context, failed).status, getattr(context, failed).data) == ("UNAVAILABLE", [])
    assert context.available is True


@pytest.mark.asyncio
async def test_weather_is_unavailable_only_when_both_endpoints_fail():
    routes = {DAILY_PATH: httpx.Response(500), ALERTS_PATH: {"unexpected": True}}
    client = _client(_jwt_settings(), routes)
    agent = RecommendationAgent(client, FakeRetriever(), FakeGenerator())
    result = await agent.run(_request())
    assert result.weather.available is False
    assert "WEATHER_UNAVAILABLE" in result.degradation_codes


@pytest.mark.asyncio
async def test_invalid_private_key_degrades_instead_of_failing_generation():
    client = _client(_jwt_settings(qweather_private_key="not-a-key"), ROUTES)
    context = await client.fetch(_request())
    assert context.available is False


def test_host_without_scheme_defaults_to_https():
    client = QWeatherClient(settings=_jwt_settings(qweather_api_host="abc.qweatherapi.com/"))
    assert client.host == "https://abc.qweatherapi.com"


def test_relative_private_key_file_resolves_from_repository_root(tmp_path, monkeypatch):
    (tmp_path / "certs").mkdir()
    (tmp_path / "certs" / "test.key").write_text("file-key", encoding="utf-8")
    monkeypatch.setattr(weather, "PROJECT_ROOT", tmp_path)
    client = QWeatherClient(settings=_jwt_settings(qweather_private_key_file="certs/test.key"))
    assert client.private_key == "file-key"
