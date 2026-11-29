# syntax=docker/dockerfile:1

# ---- Build stage ----
FROM eclipse-temurin:21-jdk AS build
WORKDIR /build

# Copy the wrapper and pom first so dependency resolution stays cached until the pom changes.
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN chmod +x mvnw \
    && ./mvnw -B -ntp dependency:go-offline

COPY src/ src/
# Tests need a live PostgreSQL and run in CI, not in the image build.
RUN ./mvnw -B -ntp -DskipTests package \
    && cp target/*.jar /build/app.jar

# ---- Runtime stage ----
FROM eclipse-temurin:21-jre
WORKDIR /app

# Run as a dedicated non-root user.
RUN groupadd --system app && useradd --system --gid app --home-dir /app app

COPY --from=build /build/app.jar /app/app.jar
RUN chown app:app /app/app.jar

USER app

# Let the JVM size its heap from the container limit (Cloud Run sets memory limits).
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"
EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
