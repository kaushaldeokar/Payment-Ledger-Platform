# syntax=docker/dockerfile:1.7
# Packages an ALREADY-BUILT service jar (run `make build` first, or just `make images`).
# Build from the repo root:
#   docker build --build-arg MODULE=payment-service --build-arg PORT=8081 -t payment-ledger/payment-service:1.0.0 .

ARG BASE_IMAGE=eclipse-temurin:17-jre

############################ layer extraction ############################
FROM ${BASE_IMAGE} AS extract
ARG MODULE
WORKDIR /build
COPY ${MODULE}/target/${MODULE}-*.jar app.jar
# Split the fat jar into layers (dependencies change rarely, application code often)
RUN java -Djarmode=tools -jar app.jar extract --layers --launcher --destination /extracted

############################ runtime ############################
FROM ${BASE_IMAGE} AS runtime
ARG PORT=8080
ARG MODULE
ARG VERSION=dev
LABEL org.opencontainers.image.title="${MODULE}" org.opencontainers.image.version="${VERSION}"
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
