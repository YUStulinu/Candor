# syntax=docker/dockerfile:1.7

# ---------- Build: compile, test-free package, split the jar into layers ----------
FROM eclipse-temurin:21-jdk-noble AS build
WORKDIR /src

# Dependencies first: this layer is cached until pom.xml changes.
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN sed -i 's/\r$//' mvnw && chmod +x mvnw
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q dependency:go-offline

COPY src/ src/
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q package -DskipTests

# Layers ordered from least to most often changed, so a code change only rebuilds the last one.
RUN java -Djarmode=tools -jar target/candor.jar extract --layers --launcher --destination /extracted

# ---------- Runtime: JRE only, unprivileged user ----------
FROM eclipse-temurin:21-jre-noble
RUN groupadd --system candor && useradd --system --gid candor --no-create-home candor
WORKDIR /app

COPY --from=build /extracted/dependencies/ ./
COPY --from=build /extracted/spring-boot-loader/ ./
COPY --from=build /extracted/snapshot-dependencies/ ./
COPY --from=build /extracted/application/ ./

USER candor
EXPOSE 8080 8081
# Size the heap from the container's memory limit; exit (and get restarted) rather than limp on after an OOM.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
HEALTHCHECK --interval=15s --timeout=3s --start-period=60s --retries=3 \
    CMD curl -fsS http://localhost:8081/actuator/health/readiness || exit 1

ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
