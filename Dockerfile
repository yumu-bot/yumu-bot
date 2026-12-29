FROM eclipse-temurin:25-jre AS java
FROM debian:trixie-slim
COPY --from=java /opt/java/openjdk /opt/java/openjdk
ENV JAVA_HOME=/opt/java/openjdk \
    PATH=/opt/java/openjdk/bin:$PATH \
    BROWSER_EXECUTABLEPATH=/usr/bin/chromium \
    PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1
RUN apt-get update && apt-get install -y --no-install-recommends \
    ca-certificates chromium fontconfig fonts-liberation fonts-noto-cjk tzdata \
    && rm -rf /var/lib/apt/lists/* \
    && useradd --create-home --home-dir /nowbot --uid 10001 nowbot
WORKDIR /nowbot
COPY target/nowbot-linux.jar app.jar
USER nowbot
ENTRYPOINT ["/opt/java/openjdk/bin/java", "-jar", "app.jar"]
