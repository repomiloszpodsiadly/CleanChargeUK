FROM eclipse-temurin:21.0.13.1_2-jdk-noble AS build
WORKDIR /workspace
COPY . .
RUN chmod +x gradlew && ./gradlew --no-daemon bootJar

FROM eclipse-temurin:21.0.13.1_2-jre-noble
RUN groupadd -r app && useradd -r -g app -s /usr/sbin/nologin app
WORKDIR /app
COPY --from=build /workspace/build/libs/*.jar app.jar
RUN chown -R app:app /app
USER app

ENV JAVA_OPTS=""

EXPOSE 8080

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar /app/app.jar"]
