FROM eclipse-temurin:21.0.13.1_2-jdk-noble AS build
WORKDIR /workspace
COPY gradlew ./gradlew
COPY gradle ./gradle
COPY settings.gradle build.gradle ./
COPY cleancharge-backend/build.gradle cleancharge-backend/gradle.lockfile ./cleancharge-backend/
COPY cleancharge-backend/src ./cleancharge-backend/src
RUN chmod +x gradlew && ./gradlew --no-daemon :cleancharge-backend:bootJar

FROM eclipse-temurin:21.0.13.1_2-jre-noble
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl ca-certificates \
    && update-ca-certificates \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd -r app \
    && useradd -r -g app -d /home/app -M -s /usr/sbin/nologin app \
    && install -d -o root -g root -m 0755 /home/app /home/app/.postgresql \
    && install -o root -g root -m 0644 /etc/ssl/certs/ca-certificates.crt /home/app/.postgresql/root.crt
WORKDIR /app
COPY --from=build /workspace/cleancharge-backend/build/libs/app.jar /app/app.jar
RUN chown -R app:app /app
USER app

EXPOSE 8080
HEALTHCHECK --interval=10s --timeout=3s --start-period=30s --retries=6 \
    CMD curl --fail --silent "http://127.0.0.1:${PORT:-8080}/actuator/health/readiness" || exit 1
STOPSIGNAL SIGTERM

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
