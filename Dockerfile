## Multi-stage build for Spring Boot (Java 21)

# ---- Build stage ----
FROM maven:3.9.6-eclipse-temurin-21-alpine AS build

WORKDIR /workspace

# Leverage build cache for dependencies
COPY pom.xml ./
COPY .mvn .mvn
COPY mvnw mvnw
RUN chmod +x mvnw || true
RUN mvn -B -q -DskipTests dependency:go-offline

# Copy sources and build
COPY src src
RUN mvn -B -DskipTests package \
    && JAR_FILE=$(ls target/*-SNAPSHOT.jar 2>/dev/null || ls target/*.jar 2>/dev/null | head -n1) \
    && cp "$JAR_FILE" /tmp/app.jar

# ---- Runtime stage ----
FROM eclipse-temurin:21-jre-alpine

ENV JAVA_OPTS=""
ENV SERVER_PORT=8080

WORKDIR /app
COPY --from=build /tmp/app.jar /app/app.jar

# Create non-root user
RUN addgroup -S app && adduser -S app -G app \
    && chown -R app:app /app
USER app

EXPOSE 8080

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar /app/app.jar"]
