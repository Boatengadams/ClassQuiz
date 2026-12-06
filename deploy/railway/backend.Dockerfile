# syntax=docker/dockerfile:1
# ClassQuiz API on Railway (RAILWAY_DOCKERFILE_PATH=deploy/railway/backend.Dockerfile, root directory /).
# The same image as ../../Dockerfile (used by Docker Compose), without its BuildKit cache mounts: Railway accepts
# cache mounts only with a per-service id (id=s/<service-id>-<path>), which can't be written in a shared file.
# Keep the two in step.

FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN ./mvnw -q -B dependency:go-offline
COPY src/ src/
RUN ./mvnw -q -B package -DskipTests \
    && cp target/quiz-server-*.jar /app.jar

FROM eclipse-temurin:21-jre
RUN groupadd --system --gid 10001 quiz \
    && useradd --system --uid 10001 --gid quiz --home-dir /app --shell /usr/sbin/nologin quiz
WORKDIR /app
COPY --from=build --chown=quiz:quiz /app.jar /app/app.jar
USER 10001:10001
ENV SPRING_PROFILES_ACTIVE=prod \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
