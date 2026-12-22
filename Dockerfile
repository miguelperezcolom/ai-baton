# One Dockerfile for the services: docker build --build-arg MODULE=baton-agent .
# MODULE is baton-control-plane, baton-agent or baton-api-mcp; their image is the last stage.
# baton-claude-code has a stage of its own, with the Claude Code CLI and a developer's toolchain:
#   docker build --build-arg MODULE=baton-claude-code --target claude-code .
ARG MODULE=baton-control-plane
ARG CLAUDE_CODE_VERSION=2.1.337

# Empty, unless the build brings a local Maven repository, as CI does: --build-context maven-repo=<directory>
FROM scratch AS maven-repo

# The jar is the same on every architecture: build it once, natively.
FROM --platform=$BUILDPLATFORM maven:3.10.2-eclipse-temurin-27 AS build
ARG MODULE
WORKDIR /src
# The mirror and the retries CI uses everywhere (.github/actions/maven)
COPY .github/actions/maven/settings.xml /etc/maven-ci.xml
ENV MAVEN_ARGS="-gs /etc/maven-ci.xml -Dmaven.repo.local.tail=/maven-repo \
 -Daether.connector.http.retryHandler.count=8 -Daether.connector.http.retryHandler.interval=5000 \
 -Daether.transport.http.retryHandler.count=8 -Daether.transport.http.retryHandler.interval=5000"
COPY pom.xml .
COPY doc/src/content/docs doc/src/content/docs
COPY baton-commons baton-commons
COPY baton-control-plane baton-control-plane
COPY baton-agent baton-agent
COPY baton-api-mcp baton-api-mcp
COPY baton-claude-code baton-claude-code
# On a developer's machine the cache mount keeps the downloads. GitHub does not keep it: there they come from
# /maven-repo, read-only.
RUN --mount=type=cache,target=/root/.m2 --mount=type=bind,from=maven-repo,target=/maven-repo \
    mvn -B -q -pl ${MODULE} -am package -DskipTests \
 && cp ${MODULE}/target/${MODULE}-*.jar /app.jar

# baton-claude-code: the service, and what Claude Code needs to work on a repository the way it
# would on a developer's machine: the CLI (pinned), git, gh, ssh, Node, a JDK and Maven. Extend
# this image for other toolchains. Runs as a non-root user; /workspaces is the only place it
# writes (a volume: the accounts' homes and work trees).
FROM node:22-bookworm-slim AS claude-code
ARG MODULE
ARG CLAUDE_CODE_VERSION
RUN apt-get update \
 && apt-get install -y --no-install-recommends git gh openssh-client ca-certificates curl procps ripgrep \
 && rm -rf /var/lib/apt/lists/* \
 && npm install -g --omit=dev "@anthropic-ai/claude-code@${CLAUDE_CODE_VERSION}" \
 && npm cache clean --force
COPY --from=eclipse-temurin:21-jdk /opt/java/openjdk /opt/java/openjdk
COPY --from=maven:3.9-eclipse-temurin-21 /usr/share/maven /usr/share/maven
ENV JAVA_HOME=/opt/java/openjdk \
    PATH=/opt/java/openjdk/bin:/usr/share/maven/bin:$PATH
RUN groupadd -r app && useradd -r -g app -u 10001 -m -d /home/app app \
 && mkdir -p /workspaces && chown app:app /workspaces
WORKDIR /opt/app
COPY --from=build --chown=app:app /app.jar app.jar
ENV JAVA_TOOL_OPTIONS="-Djava.io.tmpdir=/tmp -XX:MaxRAMPercentage=50" \
    BATON_CLAUDE_CODE_WORKSPACES=/workspaces \
    BATON_CLAUDE_CODE_BINARY=claude
LABEL org.opencontainers.image.source="https://github.com/miguelperezcolom/ai-baton" \
      org.opencontainers.image.licenses="Apache-2.0" \
      org.opencontainers.image.title="baton-claude-code"
USER app
VOLUME ["/workspaces"]
ENTRYPOINT ["java", "-jar", "app.jar"]

FROM eclipse-temurin:25-jre-alpine AS runtime
ARG MODULE
RUN addgroup -S app && adduser -S -G app -u 10001 app
WORKDIR /opt/app
COPY --from=build --chown=app:app /app.jar app.jar
ENV JAVA_TOOL_OPTIONS="-Djava.io.tmpdir=/tmp -XX:MaxRAMPercentage=75"
LABEL org.opencontainers.image.source="https://github.com/miguelperezcolom/ai-baton" \
      org.opencontainers.image.licenses="Apache-2.0" \
      org.opencontainers.image.title="${MODULE}"
USER app
ENTRYPOINT ["java", "-jar", "app.jar"]
