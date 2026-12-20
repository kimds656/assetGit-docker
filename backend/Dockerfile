# asset-cms 서버 이미지. 내부망에서는 REGISTRY 를 사내 미러로 준다(예: --build-arg REGISTRY=registry.local/).
ARG REGISTRY=
FROM ${REGISTRY}maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
# 사내 Maven 미러: settings.xml 을 build/settings.xml 로 두면 쓴다(없으면 기본 중앙 저장소)
COPY pom.xml ./
COPY docker/ docker/
RUN --mount=type=cache,target=/root/.m2 \
    S=""; [ -f docker/settings.xml ] && S="-s docker/settings.xml"; \
    mvn -B -q $S dependency:go-offline
COPY src/ src/
ARG SKIP_TESTS=false
RUN --mount=type=cache,target=/root/.m2 \
    S=""; [ -f docker/settings.xml ] && S="-s docker/settings.xml"; \
    mvn -B $S -DskipTests=${SKIP_TESTS} package

FROM ${REGISTRY}eclipse-temurin:21-jre
RUN groupadd -r app && useradd -r -g app -d /app app && mkdir -p /app /opt/jdbc && chown app:app /app
WORKDIR /app
COPY --from=build /src/target/asset-cms-backend.jar app.jar
COPY --chmod=755 docker/entrypoint.sh /app/entrypoint.sh
USER app
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 \
  CMD wget -qO- http://127.0.0.1:8080/actuator/health/liveness >/dev/null 2>&1 || exit 1
ENTRYPOINT ["/app/entrypoint.sh"]
