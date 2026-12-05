# One Dockerfile for the three services: docker build --build-arg MODULE=baton-agent .
# MODULE is baton-control-plane, baton-agent or baton-api-mcp.
ARG MODULE=baton-control-plane

# The jar is the same on every architecture: build it once, natively.
FROM --platform=$BUILDPLATFORM maven:3.9-eclipse-temurin-21 AS build
ARG MODULE
WORKDIR /src
# The poms first, so a source change does not download the dependencies again.
COPY pom.xml .
COPY baton-commons/pom.xml baton-commons/
COPY baton-control-plane/pom.xml baton-control-plane/
COPY baton-agent/pom.xml baton-agent/
COPY baton-api-mcp/pom.xml baton-api-mcp/
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -q -pl ${MODULE} -am dependency:go-offline -DskipTests || true
COPY doc/src/content/docs doc/src/content/docs
COPY baton-commons baton-commons
COPY baton-control-plane baton-control-plane
COPY baton-agent baton-agent
COPY baton-api-mcp baton-api-mcp
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -q -pl ${MODULE} -am package -DskipTests \
 && cp ${MODULE}/target/${MODULE}-*.jar /app.jar

FROM eclipse-temurin:21-jre-alpine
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
