FROM eclipse-temurin:21-jre-alpine

WORKDIR /app
COPY app.jar /app/app.jar

RUN addgroup -S spring && adduser -S spring -G spring \
    && mkdir -p /app/logs \
    && chown -R spring:spring /app/logs

USER spring:spring

ENTRYPOINT ["java", "-XX:MaxRAMPercentage=65.0", "-Xms128m", "-XX:+ExitOnOutOfMemoryError", "-jar", "/app/app.jar"]
