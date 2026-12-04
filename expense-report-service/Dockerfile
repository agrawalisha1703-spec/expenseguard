# syntax=docker/dockerfile:1
# Dockerfile for expense-report-service
#
# Stage 1 - build: maven:3.9-eclipse-temurin-17 has JDK + Maven, so no tooling is needed on the host.
# Stage 2 - runtime: eclipse-temurin:17-jre-jammy (~270 MB vs ~470 MB for the JDK image):
#   JRE only (no compiler = smaller attack surface). Chosen over -alpine because Temurin publishes no
#   arm64 Alpine image - jammy is multi-arch (Apple Silicon dev + amd64 clusters) and glibc-based.
#   Temurin is the vendor-neutral, TCK-certified OpenJDK build.

FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /src
# Dependencies first -> cached layer, re-downloaded only when pom.xml changes
COPY pom.xml .
RUN --mount=type=cache,target=/root/.m2 mvn -q -B dependency:go-offline
COPY src ./src
RUN --mount=type=cache,target=/root/.m2 mvn -q -B -DskipTests package \
 && java -Djarmode=layertools -jar target/app.jar extract --destination /layers

FROM eclipse-temurin:17-jre-jammy
RUN groupadd --system app && useradd --system --gid app app \
 && apt-get update && apt-get install -y --no-install-recommends wget && rm -rf /var/lib/apt/lists/*
WORKDIR /app
# Spring Boot layered jar: rarely-changing layers first for faster rebuilds/pushes
COPY --from=build /layers/dependencies/ ./
COPY --from=build /layers/spring-boot-loader/ ./
COPY --from=build /layers/snapshot-dependencies/ ./
COPY --from=build /layers/application/ ./
USER app
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
EXPOSE 8080
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS org.springframework.boot.loader.launch.JarLauncher"]
