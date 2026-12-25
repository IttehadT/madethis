# Separate compilation from execution. No compiler, dependency cache or test
# transport is needed in the final Java runtime.
FROM eclipse-temurin:21-jdk-jammy@sha256:22f88be5b263ffcbe2e2d70eeea13478a6010736146194f0bfb7f68d91d5bbf1 AS build
WORKDIR /build
COPY backend/ ./
RUN sh mvnw -B -ntp -DskipTests package

FROM eclipse-temurin:21-jre-jammy@sha256:c49679030e6d840bd2ec87f6f0fe4bef44f788db4b80128c2b09f71563aa1a7f
WORKDIR /app
COPY --from=build /build/target/platform-*.jar platform.jar
USER 10001:10001
ENTRYPOINT ["java", "-Xmx384m", "-jar", "/app/platform.jar"]
