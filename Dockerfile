# Base images are pinned by version and digest; Dependabot (docker ecosystem) keeps both current.

# Stage 1: Build frontend
FROM node:26.15.0-alpine@sha256:86e5f875d14818ce8131f24a3e8936c20694140045b8f03b645e60534852424e AS frontend-build
WORKDIR /app/frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --ignore-scripts
COPY frontend/ ./
RUN npm run build

# Stage 2: Build backend
FROM eclipse-temurin:25.0.5.1_2-jdk-alpine@sha256:22edbb1021420ae6e248519d1af07577742314d67d4c60fcbb2e285b7e47fa78 AS backend-build
WORKDIR /app
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
COPY local-repo/ local-repo/
RUN chmod +x mvnw && ./mvnw dependency:go-offline -B
COPY src/ src/
COPY --from=frontend-build /app/src/main/resources/static/ src/main/resources/static/
# The image only packages: tests and the Checkstyle gate run in the Backend CI job (`./mvnw clean verify`), and
# build-config/ is deliberately not copied into this stage.
RUN ./mvnw clean package -DskipTests -Dcheckstyle.skip=true -B

# Stage 3: Run
FROM eclipse-temurin:25.0.5.1_2-jre-alpine@sha256:69c2a26e9894016e274c880fa542956d005b3755f84db765145185e87405bd89
WORKDIR /app
# Cosmetic: makes log timestamps read local. Alarm scheduling does NOT depend on this — it uses
# the explicit liminal.timezone property, so a change here cannot move any alarm.
ENV TZ=Europe/London
# The app runs as an unprivileged user. It writes nothing under /app (the prod profile uses
# Postgres), only to /tmp, which every user can write.
RUN addgroup -S -g 10001 liminal && adduser -S -u 10001 -G liminal -H -h /app liminal
COPY --from=backend-build --chown=liminal:liminal /app/target/*.jar app.jar
USER 10001
EXPOSE 8080
# /actuator/health is public (SecurityConfig) and returns 503 when the app is DOWN, which makes
# `wget --spider` fail. The start period covers Spring Boot and Quartz start-up.
HEALTHCHECK --interval=30s --timeout=5s --start-period=90s --retries=3 \
  CMD ["wget", "-q", "--spider", "http://127.0.0.1:8080/actuator/health"]
# Compact object headers (JEP 519): smaller object headers, so a smaller heap. In the ENTRYPOINT so the image carries it
# wherever it runs. There is no AppCDS or AOT cache here; one would have to be created with the same flag.
ENTRYPOINT ["java", "-XX:+UseCompactObjectHeaders", "-jar", "app.jar", "--spring.profiles.active=prod"]
