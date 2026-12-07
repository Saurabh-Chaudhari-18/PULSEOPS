# PulseOps backend — built from source, run as a non-root user on a JRE-only image.
# Build context: the backend/ directory (see deployment/docker-compose.yml).

FROM maven:3.10.0-eclipse-temurin-27 AS build
WORKDIR /src
COPY pom.xml .
COPY src ./src
# Tests run in CI / the IDE against a real PostgreSQL (docs/DEVELOPMENT.md), not in the image build.
# The Maven repository is a BuildKit cache, so rebuilds do not download dependencies again.
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -DskipTests package \
 && cp target/pulseops-backend-*.jar /tmp/app.jar

FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S pulseops && adduser -S -G pulseops -u 10001 pulseops
WORKDIR /srv
COPY --from=build /tmp/app.jar app.jar
USER pulseops
# Size the heap from the container's memory limit; exit (and let Docker restart) on OOM.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=70 -XX:+ExitOnOutOfMemoryError"
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=5s --start-period=90s --retries=5 \
  CMD wget -q -O /dev/null http://127.0.0.1:8080/actuator/health || exit 1
ENTRYPOINT ["java", "-jar", "/srv/app.jar"]
