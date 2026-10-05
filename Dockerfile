# Multi-stage build: compile with the full Maven+JDK image, run with a slim JRE-only
# image. This keeps the final image small (no build tools shipped) and is the standard
# pattern for Java services.

FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app
COPY pom.xml .
# Download dependencies as a separate layer so they're cached between builds unless
# pom.xml changes - speeds up repeated local builds significantly.
RUN mvn dependency:go-offline
COPY src ./src
RUN mvn package -DskipTests

FROM eclipse-temurin:17-jre-alpine
WORKDIR /app
COPY --from=build /app/target/*.jar app.jar

# Runs as a non-root user - a small but real security practice worth having even in a
# portfolio project.
RUN addgroup -S appgroup && adduser -S appuser -G appgroup
USER appuser

EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
