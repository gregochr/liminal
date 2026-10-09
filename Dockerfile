# Stage 1: Build frontend
FROM node:26-alpine AS frontend-build
WORKDIR /app/frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --legacy-peer-deps
COPY frontend/ ./
RUN npm run build

# Stage 2: Build backend
FROM eclipse-temurin:25-jdk-alpine AS backend-build
WORKDIR /app
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
COPY local-repo/ local-repo/
RUN chmod +x mvnw && ./mvnw dependency:go-offline -B
COPY src/ src/
COPY --from=frontend-build /app/src/main/resources/static/ src/main/resources/static/
RUN ./mvnw clean package -DskipTests -B

# Stage 3: Run
FROM eclipse-temurin:25-jre-alpine
WORKDIR /app
# Cosmetic: makes log timestamps read local. Alarm scheduling does NOT depend on this — it uses
# the explicit liminal.timezone property, so a change here cannot move any alarm.
ENV TZ=Europe/London
COPY --from=backend-build /app/target/*.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar", "--spring.profiles.active=prod"]
