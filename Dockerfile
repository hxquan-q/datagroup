# The version script keeps this default in sync with the root POM.
ARG PROJECT_VERSION=0.16.0
ARG APP_VERSION=${PROJECT_VERSION}

# ==========================================
# Stage 1: Build Frontend and Documentation
# ==========================================
FROM node:24-alpine AS frontend-builder

WORKDIR /build

# Enable the pnpm version pinned in frontend/package.json
RUN corepack enable && corepack prepare pnpm@12.16.1 --activate

# Copy package files for dependency caching
COPY frontend/package.json frontend/pnpm-lock.yaml frontend/pnpm-workspace.yaml ./frontend/

# Install frontend dependencies
WORKDIR /build/frontend
RUN pnpm install --frozen-lockfile

# Copy frontend and docs source
WORKDIR /build
COPY frontend ./frontend
COPY docs ./docs

# Set PATH so docs build finds vitepress binaries when changing directory
ENV PATH="/build/frontend/node_modules/.bin:$PATH"

# Pass build-time version into frontend build environment
ARG APP_VERSION
ENV VITE_APP_VERSION=$APP_VERSION

# Ensure root is treated as ESM for VitePress config resolution
RUN echo '{"type": "module"}' > /build/package.json

# Symlink node_modules so docs directory can resolve shared dependencies
RUN ln -s /build/frontend/node_modules /build/node_modules

# Build documentation (VitePress) and frontend (Vue 3 SPA)
WORKDIR /build/frontend
RUN cd ../docs/user-guide && vitepress build . \
    && cd /build/frontend && vue-tsc -b \
    && vite build

# ==========================================
# Stage 2: Build Backend Standalone Fat JAR
# ==========================================
FROM maven:3.9-eclipse-temurin-21-alpine AS backend-builder

WORKDIR /build

# Copy root pom and backend pom for dependency caching
COPY pom.xml ./
COPY backend/pom.xml ./backend/

# Copy backend source code
COPY backend ./backend

# Copy built frontend & docs dist into backend static resources
COPY --from=frontend-builder /build/frontend/dist /build/backend/app/src/main/resources/static

# Build Spring Boot Fat JAR
ARG PROJECT_VERSION
RUN --mount=type=cache,target=/root/.m2 mvn clean package -DskipTests -f backend/pom.xml \
    && mv "backend/app/target/dati-app-${PROJECT_VERSION}.jar" /build/app.jar \
    && jar xf app.jar META-INF/maven/com.dati/dati-app/pom.properties \
        BOOT-INF/classes/static/index.html BOOT-INF/classes/static/docs/index.html \
    && grep -Fx "version=${PROJECT_VERSION}" META-INF/maven/com.dati/dati-app/pom.properties \
    && test -s BOOT-INF/classes/static/index.html \
    && test -s BOOT-INF/classes/static/docs/index.html

# ==========================================
# Stage 3: Production Runtime (JRE 21 Alpine)
# ==========================================
FROM eclipse-temurin:21-jre-alpine

ARG APP_VERSION
LABEL org.opencontainers.image.version="${APP_VERSION}"

WORKDIR /app

# Ensure directory for H2 embedded database file persistence
RUN mkdir -p /app/db

COPY --from=backend-builder /build/app.jar app.jar

# Environment defaults
ENV SPRING_PROFILES_ACTIVE=prod \
    JAVA_OPTS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0 -Dfile.encoding=UTF-8" \
    SERVER_PORT=8085

EXPOSE 8085

VOLUME ["/app/db"]

HEALTHCHECK --interval=10s --timeout=3s --start-period=15s --retries=3 \
  CMD wget -q --spider http://localhost:8085/actuator/health || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
