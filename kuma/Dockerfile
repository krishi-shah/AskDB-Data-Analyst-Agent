FROM eclipse-temurin:21-jre-jammy
RUN apt-get update && apt-get install -y --no-install-recommends python3-venv \
    && rm -rf /var/lib/apt/lists/*
RUN python3 -m venv /opt/runner
ENV PATH="/opt/runner/bin:${PATH}"
WORKDIR /lesson
RUN python -m pip install --no-cache-dir "kuma-defuzex[otlp]==0.3.10"
COPY evaluate.py preflight.py java_session.py local_model.py ./
COPY requirement.md my-agent.jar /workspace/
COPY sample_store.db /workspace/data/
# AskDB runs read-only against the copied dataset and calls the host's Ollama.
ENV ASKDB_HOME=/tmp/askdb ASKDB_POLICY=local_only \
    OLLAMA_URL=http://host.docker.internal:11434 OLLAMA_MODEL=qwen2.5-coder:7b \
    ASKDB_MAX_STEPS=5 ASKDB_MAX_REPAIRS=2 ASKDB_LLM_TIMEOUT_S=60 ASKDB_EVAL_DEADLINE_S=105
ENV OTEL_TRACES_EXPORTER=otlp OTEL_METRICS_EXPORTER=none OTEL_LOGS_EXPORTER=none
ENV PYTHONUNBUFFERED=1
CMD ["python", "evaluate.py"]
