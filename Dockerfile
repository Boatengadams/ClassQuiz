# syntax=docker/dockerfile:1
# ClassQuiz API: build with the Maven wrapper on a JDK, run the jar on a JRE as a non-root user.
# No BuildKit cache mounts (Railway rejects them without a per-service id). The dependencies get their own layer
# instead, so a change in src/ alone doesn't download them again. Tests are skipped here; CI runs them.

FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN ./mvnw -q -B -ntp dependency:go-offline
COPY src/ src/
# Not offline (-o): go-offline can miss artifacts that dependency mediation picks at package time (B29 added
# Sentry and Actuator, and commons-io then went missing). Anything missed is fetched here instead.
RUN ./mvnw -q -B -ntp package -DskipTests \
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
