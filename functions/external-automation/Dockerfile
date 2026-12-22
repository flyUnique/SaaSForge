ARG BASE_IMAGE=saasforge/external-automation-base:local
ARG FUNCTION_PORT=9000
FROM ${BASE_IMAGE}
ARG FUNCTION_PORT=9000

USER root
WORKDIR /app

COPY pyproject.toml ./
COPY src ./src

# 依赖已在基础镜像中；这里只重装业务包，代码变更时构建会快很多。
RUN pip install --no-cache-dir --no-deps --force-reinstall . \
    && chown -R appuser:appuser /app \
    && rm -rf /root/.cache/pip /tmp/*

USER appuser

ENV PYTHONUNBUFFERED=1
ENV PORT=${FUNCTION_PORT}
EXPOSE ${FUNCTION_PORT}

# 默认 9000 适配阿里云 Function Compute 与腾讯云 SCF 自定义容器。
# 华为云 FunctionGraph 自定义镜像事件函数构建时使用：
#   docker build --build-arg FUNCTION_PORT=8000 ...
CMD ["python", "-m", "saasforge_external_automation"]
