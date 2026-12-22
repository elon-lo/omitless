import pytest
from fastapi.testclient import TestClient

from fake_providers import FakeGenerator, FakeRetriever, FakeWeather
from omitless_agent.agent import RecommendationAgent
from omitless_agent.api import create_app
from omitless_agent.settings import Settings


class UnreadyRetriever(FakeRetriever):
    async def ensure_ready(self):
        raise RuntimeError("knowledge collection is missing")


def test_agent_app_refuses_to_start_without_a_ready_knowledge_base():
    agent = RecommendationAgent(FakeWeather(), UnreadyRetriever(), FakeGenerator())
    app = create_app(agent=agent, settings=Settings(internal_service_token="test-token"))

    with pytest.raises(RuntimeError, match="knowledge collection is missing"):
        with TestClient(app):
            pass


def test_agent_app_disables_openapi_docs_and_rejects_bad_token():
    agent = RecommendationAgent(FakeWeather(), FakeRetriever(), FakeGenerator())
    app = create_app(agent=agent, settings=Settings(internal_service_token="test-token"))

    with TestClient(app) as client:
        assert client.get("/docs").status_code == 404
        assert client.get("/redoc").status_code == 404
        assert client.get("/openapi.json").status_code == 404
        assert client.post("/internal/v1/recommendations/stream", json={}).status_code == 401
        resp = client.post(
            "/internal/v1/recommendations/stream",
            json={},
            headers={"Authorization": "Bearer wrong-token"},
        )
        assert resp.status_code == 401
