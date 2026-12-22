"""QWeather client fetching the daily forecast and current alerts for one trip"""

from __future__ import annotations

import asyncio
import logging
import math
import time
from collections.abc import Callable
from datetime import datetime, timedelta
from pathlib import Path
from typing import Any

import httpx
import jwt

from .models import (
    BUSINESS_TIMEZONE,
    AgentRequest,
    DailyWeather,
    WeatherAlert,
    WeatherContext,
    WeatherPart,
)
from .settings import PROJECT_ROOT, Settings, load_settings

logger = logging.getLogger(__name__)

Parser = Callable[[dict[str, Any], AgentRequest], list[Any]]


class QWeatherClient:
    """Fetch the daily forecast and current alerts concurrently, each degrading on its own"""

    def __init__(
        self, client: httpx.AsyncClient | None = None, settings: Settings | None = None,
    ) -> None:
        """Initialize from settings; an injected HTTP client is used as-is and never closed"""
        settings = settings or load_settings()
        host = settings.qweather_api_host.strip().rstrip("/")
        has_scheme = host.startswith(("http://", "https://")) or not host
        self.host = host if has_scheme else f"https://{host}"
        self.project_id = settings.qweather_project_id
        self.key_id = settings.qweather_key_id
        self.private_key = settings.qweather_private_key
        if settings.qweather_private_key_file:
            key_path = Path(settings.qweather_private_key_file).expanduser()
            key_path = key_path if key_path.is_absolute() else PROJECT_ROOT / key_path
            if key_path.is_file():
                self.private_key = key_path.read_text(encoding="utf-8")
        self.api_key = settings.qweather_api_key
        self.timeout = float(settings.qweather_request_timeout_seconds)
        self._client = client
        self._owns_client = client is None

    @property
    def auth_mode(self) -> str | None:
        """JWT when all three JWT credentials are set (official recommendation), else API_KEY"""
        if self.project_id and self.key_id and self.private_key:
            return "JWT"
        return "API_KEY" if self.api_key else None

    async def start(self) -> None:
        """Create the process-lifetime HTTP client shared by every request"""
        if self._client is None:
            # 连接失败多是瞬时故障，重试一次；鉴权、参数错误和限流重试也不会成功
            transport = httpx.AsyncHTTPTransport(retries=1)
            self._client = httpx.AsyncClient(base_url=self.host, transport=transport)

    async def aclose(self) -> None:
        """Close the HTTP client this instance created"""
        if self._owns_client and self._client is not None:
            await self._client.aclose()
            self._client = None

    async def fetch(self, request: AgentRequest) -> WeatherContext:
        """Fetch both endpoints concurrently; a failed endpoint is marked unavailable alone"""
        try:
            headers = self._auth_headers()
        except Exception as error:
            logger.warning("和风天气认证失败 error=%r", error)
            return WeatherContext()
        await self.start()
        point = f"{request.destination_latitude:.2f}/{request.destination_longitude:.2f}"
        daily, alerts = await asyncio.gather(
            self._part(request, f"/weather/v1/daily/{point}", {"days": "10"}, headers, _daily),
            self._part(request, f"/weatheralert/v1/current/{point}", {}, headers, _alerts),
        )
        # 各接口的结果由调用方的天气查询阶段日志一并记录
        return WeatherContext(daily=daily, alerts=alerts)

    async def _part(
        self, request: AgentRequest, path: str, params: dict[str, str],
        headers: dict[str, str], parse: Parser,
    ) -> WeatherPart[Any]:
        assert self._client is not None
        try:
            response = await self._client.get(
                path, params={**params, "localTime": "true", "lang": "zh"},
                headers=headers, timeout=self.timeout,
            )
            response.raise_for_status()
            return WeatherPart(status="SUCCESS", data=parse(response.json(), request))
        except Exception as error:
            logger.warning("天气接口降级 endpoint=%s error=%r", path.split("/")[1], error)
            return WeatherPart()

    def _auth_headers(self) -> dict[str, str]:
        if self.auth_mode == "API_KEY":
            return {"X-QW-Api-Key": self.api_key}
        if self.auth_mode is None:
            raise RuntimeError("QWeather credentials are not configured")
        now = int(time.time())
        token = jwt.encode(
            {"sub": self.project_id, "iat": now - 30, "exp": now + 900},
            self.private_key, algorithm="EdDSA", headers={"kid": self.key_id},
        )
        return {"Authorization": f"Bearer {token}"}


def _daily(payload: dict[str, Any], request: AgentRequest) -> list[DailyWeather]:
    """Keep the forecast days that fall on the trip, without inventing missing values"""
    days = payload.get("days")
    if not isinstance(days, list) or not days:
        raise ValueError("daily forecast is missing days")
    trip_dates = {request.start_date + timedelta(days=n) for n in range(request.travel_days)}
    result: list[DailyWeather] = []
    for raw in days:
        start = _parse_datetime(_nested(raw, "forecastStartTime"))
        day = start.astimezone(BUSINESS_TIMEZONE).date() if start else None
        if day not in trip_dates:
            continue
        periods = [raw.get("daytime"), raw.get("nighttime")]
        # 0 表示预报无降水，必须保留；两段都缺失时才是未知
        amounts = [v for p in periods
                   if (v := _number(_nested(p, "precipitation", "amount", "value"))) is not None]
        chances = [v for p in periods
                   if (v := _number(_nested(p, "precipitation", "probability"))) is not None]
        result.append(DailyWeather(
            date=day,
            conditionDay=_text(_nested(periods[0], "condition", "text")),
            conditionNight=_text(_nested(periods[1], "condition", "text")),
            tempMin=_number(_nested(raw, "temperatureMin", "value")),
            tempMax=_number(_nested(raw, "temperatureMax", "value")),
            precipitationMm=sum(amounts) if amounts else None,
            precipitationProbability=max(chances) if chances else None,
            uvIndexMax=_number(raw.get("uvIndexMax")),
        ))
    return sorted(result, key=lambda item: item.date)


def _alerts(payload: dict[str, Any], request: AgentRequest) -> list[WeatherAlert]:
    """Drop cancelled and superseded alerts, then those whose period misses the trip"""
    alerts = payload.get("alerts")
    if not isinstance(alerts, list):
        if _nested(payload, "metadata", "zeroResult") is True:
            return []
        raise ValueError("weather alerts are missing alerts")
    records = [raw for raw in alerts if _text(_nested(raw, "id"))]
    # 解除消息自身也有有效期，须先处理替代关系，不能仅按时间把它当成灾害预警
    superseded: set[str] = set()
    for raw in records:
        ids = _nested(raw, "messageType", "supersedes")
        if _nested(raw, "messageType", "code") in {"update", "cancel"} and isinstance(ids, list):
            superseded.update(value for value in ids if isinstance(value, str))
    trip_start = datetime.combine(request.start_date, datetime.min.time(), BUSINESS_TIMEZONE)
    trip_end = trip_start + timedelta(days=request.travel_days)
    result: list[WeatherAlert] = []
    for raw in records:
        if raw["id"] in superseded or _nested(raw, "messageType", "code") == "cancel":
            continue
        alert = WeatherAlert(
            id=str(raw["id"]),
            title=(
                _text(raw.get("headline"))
                or _text(_nested(raw, "eventType", "name"))
                or "天气预警"
            ),
            severity=_text(raw.get("severity")),
            color=_text(_nested(raw, "color", "code")),
            description=_text(raw.get("description")),
            instruction=_text(raw.get("instruction")),
            effectiveAt=_parse_datetime(raw.get("effectiveTime")),
            expiresAt=_parse_datetime(raw.get("expireTime")),
        )
        # 起止时间不全时无法判断是否与行程相交，保守保留
        start, end = alert.effective_at, alert.expires_at
        if start is None or end is None or (start < trip_end and end > trip_start):
            result.append(alert)
    return result


def _nested(value: Any, *keys: str) -> Any:
    for key in keys:
        value = value.get(key) if isinstance(value, dict) else None
    return value


def _text(value: Any) -> str | None:
    return (str(value).strip() or None) if value is not None else None


def _number(value: Any) -> float | None:
    try:
        number = float(value)
    except (TypeError, ValueError):
        return None
    return number if math.isfinite(number) else None


def _parse_datetime(value: Any) -> datetime | None:
    """Parse an ISO timestamp only when it carries an explicit offset"""
    try:
        parsed = datetime.fromisoformat(str(value).replace("Z", "+00:00"))
    except ValueError:
        return None
    return parsed if parsed.tzinfo is not None else None
