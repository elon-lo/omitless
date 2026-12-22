"""Logging configuration, request id correlation and stage timings"""

from __future__ import annotations

import asyncio
import logging
import time
from collections.abc import Iterator
from contextlib import contextmanager
from contextvars import ContextVar
from datetime import datetime
from typing import Any
from uuid import UUID

from .models import BUSINESS_TIMEZONE

# 与 Java 统一前四列：东八区时间、级别、服务名、requestId（没有时写 -）
LOG_FORMAT = "%(asctime)s %(levelname)5s [omitless-agent] [%(request_id)s] %(name)s : %(message)s"
HANDLER_NAME = "omitless"

_request_id: ContextVar[str] = ContextVar("request_id", default="-")


class _Formatter(logging.Formatter):
    """ISO 8601 timestamps with milliseconds and offset, matching the Java pattern"""

    def formatTime(self, record: logging.LogRecord, datefmt: str | None = None) -> str:
        created = datetime.fromtimestamp(record.created, BUSINESS_TIMEZONE)
        return created.isoformat(timespec="milliseconds")


def configure_logging() -> None:
    """Enable application INFO in the shared format without changing third-party logger levels

    Safe to call repeatedly; uvicorn's own loggers are routed to the same handler
    """
    _install_record_factory()
    logging.addLevelName(logging.WARNING, "WARN")
    root = logging.getLogger()
    if not any(handler.get_name() == HANDLER_NAME for handler in root.handlers):
        handler = logging.StreamHandler()
        handler.set_name(HANDLER_NAME)
        # 绕过记录工厂创建的记录没有 request_id，按缺失处理
        handler.setFormatter(_Formatter(LOG_FORMAT, defaults={"request_id": "-"}))
        root.addHandler(handler)
    logging.getLogger("omitless_agent").setLevel(logging.INFO)
    # uvicorn 启动时给自己的 logger 配了独立格式的 handler，改为交给根 logger 统一输出
    for name in ("uvicorn", "uvicorn.access"):
        uvicorn_logger = logging.getLogger(name)
        uvicorn_logger.handlers.clear()
        uvicorn_logger.propagate = True


def _install_record_factory() -> None:
    """Stamp every record with the current request id, third-party records included"""
    previous = logging.getLogRecordFactory()
    if getattr(previous, "omitless", False):
        return

    def factory(*args: Any, **kwargs: Any) -> logging.LogRecord:
        record = previous(*args, **kwargs)
        record.request_id = _request_id.get()
        return record

    factory.omitless = True  # type: ignore[attr-defined]
    logging.setLogRecordFactory(factory)


def bind_request_id(request_id: UUID) -> None:
    """Attach the request id to logs of the current task and the tasks it creates

    Call it at the start of a task created per request; the task's context ends with it
    """
    _request_id.set(str(request_id))


@contextmanager
def log_stage(logger: logging.Logger, stage: str, **fields: Any) -> Iterator[dict[str, Any]]:
    """Time operations using only explicitly selected summary fields

    A failure records only its type here; whoever handles the exception logs its message
    """
    started = time.perf_counter()
    outcome = "完成"
    try:
        yield fields
    except asyncio.CancelledError:
        outcome = "取消"
        raise
    except Exception as error:
        outcome = "失败"
        fields["errorType"] = type(error).__name__
        raise
    finally:
        logger.info(
            "%s%s durationMs=%d%s",
            stage, outcome, (time.perf_counter() - started) * 1000, _fields(fields),
        )


def join_values(values: Any) -> str:
    """Render a list field as comma-separated values, or - when empty"""
    return ",".join(str(value) for value in values) or "-"


def _fields(fields: dict[str, Any]) -> str:
    return "".join(f" {key}={value}" for key, value in fields.items())
