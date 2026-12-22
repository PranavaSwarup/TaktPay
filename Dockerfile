# One Dockerfile for every service. Build the jars first (mvn package), then for example:
#   docker build --build-arg SERVICE=wallet-service -t taktpay/wallet-service:local .

# Stage 1: split the jar into layers. Libraries rarely change and our code often does, so with separate
# layers a new release only uploads and downloads our few hundred kilobytes.
FROM eclipse-temurin:21-jre-alpine AS layers
ARG SERVICE
WORKDIR /build
COPY ${SERVICE}/target/app.jar app.jar
RUN java -Djarmode=tools -jar app.jar extract --layers --destination extracted

# Stage 2: the image that runs. It has a Java runtime but no compiler or build tools.
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
# /data is only used by mock-bank, which keeps its memory there.
RUN addgroup -S taktpay && adduser -S taktpay -G taktpay && mkdir /data && chown taktpay:taktpay /data
COPY --from=layers /build/extracted/dependencies/ ./
COPY --from=layers /build/extracted/spring-boot-loader/ ./
COPY --from=layers /build/extracted/snapshot-dependencies/ ./
COPY --from=layers /build/extracted/application/ ./
# Don't run as root: if someone breaks into the app, they get as little power as possible.
USER taktpay

# MaxRAMPercentage: size the heap from the container's memory limit; the rest is for threads and classes.
# ExitOnOutOfMemoryError: a crashed container gets restarted, a half-broken one does not.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=50", "-XX:+UseSerialGC", "-Xss512k", "-XX:+ExitOnOutOfMemoryError", "-jar", "app.jar"]
