# syntax=docker/dockerfile:1.7

ARG BASE_IMAGE=eclipse-temurin:17-jre

FROM ${BASE_IMAGE} AS extract
WORKDIR /build
COPY target/reconciliation-service-*.jar app.jar
RUN java -Djarmode=tools -jar app.jar extract --layers --launcher --destination /extracted

FROM ${BASE_IMAGE} AS runtime
ARG PORT=8083
ARG VERSION=dev
LABEL org.opencontainers.image.title="reconciliation-service" org.opencontainers.image.version="${VERSION}"
ENV PORT=${PORT} \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"

RUN groupadd --system app && useradd --system --gid app --uid 10001 app
WORKDIR /app

COPY --from=extract --chown=app:app /extracted/dependencies/ ./
COPY --from=extract --chown=app:app /extracted/spring-boot-loader/ ./
COPY --from=extract --chown=app:app /extracted/snapshot-dependencies/ ./
COPY --from=extract --chown=app:app /extracted/application/ ./

USER app
EXPOSE ${PORT}
HEALTHCHECK --interval=15s --timeout=3s --start-period=40s --retries=5 \
    CMD bash -c 'exec 3<>/dev/tcp/127.0.0.1/${PORT}' || exit 1

ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]

