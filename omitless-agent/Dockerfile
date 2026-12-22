FROM python:3.11-slim

ENV PYTHONUNBUFFERED=1 \
    PYTHONDONTWRITEBYTECODE=1

WORKDIR /workspace/omitless-agent

# 只装运行时依赖，pytest 和评测用的模型库在 requirements-dev.txt，不进镜像
ARG PIP_INDEX_URL=https://pypi.org/simple
COPY requirements.txt .
RUN pip install --no-cache-dir -i "${PIP_INDEX_URL}" -r requirements.txt

# 复制代码、配置与知识卡；知识卡随镜像发布，Agent 启动时按指纹自动入库
COPY omitless_agent ./omitless_agent
COPY knowledge ./knowledge
COPY pyproject.toml .

EXPOSE 8000

# 关掉访问日志：健康检查每 5 秒一行会挤掉业务日志，业务请求已有收到与结束两行
CMD ["python", "-m", "uvicorn", "omitless_agent.api:create_app", "--factory", "--host", "0.0.0.0", "--port", "8000", "--no-access-log"]
