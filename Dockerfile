# Lens-Lock as one container: the Java backend also serves the web page.

FROM node:22-slim AS web
WORKDIR /web
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci
COPY frontend/ ./
RUN npm run build

FROM maven:3.9-eclipse-temurin-21 AS server
WORKDIR /app
COPY pom.xml ./
RUN mvn -q -B dependency:go-offline
COPY src/main ./src/main
COPY --from=web /web/dist ./src/main/resources/static
RUN mvn -q -B package -DskipTests

FROM eclipse-temurin:21-jre
# ExifTool is a Perl program. The release is pinned and checked before it is unpacked.
ARG EXIFTOOL_VERSION=13.71
ARG EXIFTOOL_SHA256=271030b6882de268b7a6b45d62289b549b1560bb2803df135c421b78f62856c7
RUN apt-get update && apt-get install -y --no-install-recommends perl curl \
    && curl -fsSL -o /tmp/exiftool.tar.gz "https://github.com/exiftool/exiftool/archive/refs/tags/${EXIFTOOL_VERSION}.tar.gz" \
    && echo "${EXIFTOOL_SHA256}  /tmp/exiftool.tar.gz" | sha256sum -c - \
    && mkdir /opt/exiftool && tar xzf /tmp/exiftool.tar.gz -C /opt/exiftool --strip-components=1 \
    && rm -rf /tmp/exiftool.tar.gz /opt/exiftool/t /opt/exiftool/html /var/lib/apt/lists/* \
    && useradd --system lenslock
COPY --from=server /app/target/lens-lock-*.jar /app.jar
USER lenslock

# Suits a small server. Override any of these in the host's settings.
ENV LENSLOCK_EXIFTOOL_PATH=/opt/exiftool/exiftool \
    LENSLOCK_MAX_UPLOAD_MB=40 \
    LENSLOCK_MAX_PARALLEL=2 \
    LENSLOCK_REQUESTS_PER_MINUTE=120
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --start-period=40s CMD curl -fs "http://localhost:${PORT:-8080}/api/capabilities" || exit 1
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=65", "-XX:+UseSerialGC", "-XX:+ExitOnOutOfMemoryError", "-jar", "/app.jar"]
