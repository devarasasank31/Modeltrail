# syntax=docker/dockerfile:1

# ---- build stage ----------------------------------------------------------
FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /workspace

# Resolve dependencies first so source changes do not invalidate the layer.
COPY services/api/pom.xml services/api/pom.xml
RUN mvn -B -q -f services/api/pom.xml dependency:go-offline || true

COPY services/api/src services/api/src
RUN mvn -B -f services/api/pom.xml package -DskipTests

# ---- runtime stage --------------------------------------------------------
# git is required by the execution engine (worktrees, diff); nodejs + npm are
# required to run the bundled fixture repository's test/build/lint commands.
FROM eclipse-temurin:21-jre-noble

RUN apt-get update \
    && apt-get install -y --no-install-recommends git nodejs npm curl \
    && rm -rf /var/lib/apt/lists/* \
    && git --version \
    && node --version

# ModelTrial must never run as root: it executes code from repositories.
RUN groupadd --system modeltrial \
    && useradd --system --gid modeltrial --home-dir /home/modeltrial \
        --create-home modeltrial \
    && mkdir -p /app /work \
    && chown -R modeltrial:modeltrial /app /work

WORKDIR /app
COPY --from=build /workspace/services/api/target/modeltrial-api-*.jar /app/app.jar
# Entrypoint is invoked through `sh`, so no executable bit is required.
COPY services/api/docker-entrypoint.sh /app/docker-entrypoint.sh

USER modeltrial

ENV MODELTRIAL_SERVER_PORT=8080 \
    MODELTRIAL_WORK_ROOT=/work \
    MODELTRIAL_ALLOWED_REPO_ROOTS= \
    JAVA_OPTS=""

EXPOSE 8080

HEALTHCHECK --interval=15s --timeout=5s --start-period=60s --retries=5 \
    CMD curl --fail --silent --show-error --max-time 4 \
        "http://127.0.0.1:${MODELTRIAL_SERVER_PORT:-8080}/api/health" >/dev/null || exit 1

ENTRYPOINT ["sh", "/app/docker-entrypoint.sh"]
