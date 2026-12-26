# Compose builds this backend image from the repository root.
# A named build stage uses the Java compiler and Maven Wrapper.
# The runtime stage starts with a smaller Java environment.
# Only the packaged Spring Boot application crosses between stages.
# Compose supplies the installation settings when the container starts.
# The final numeric user runs without root privileges.
# Separate compilation from execution. No compiler, dependency cache or test
# transport is needed in the final Java runtime.
# Pin the Java 21 development kit by digest and call this stage build.
FROM eclipse-temurin:21-jdk-jammy@sha256:22f88be5b263ffcbe2e2d70eeea13478a6010736146194f0bfb7f68d91d5bbf1 AS build
# fix: The wrapper pins the checksum of Maven's ZIP. Without unzip it fetches
# a tar.gz instead, whose bytes cannot match that checksum. Install unzip only
# in this build stage, before copying sources so edits can reuse the layer.
RUN apt-get update \
    && apt-get install -y --no-install-recommends unzip \
    && rm -rf /var/lib/apt/lists/*
# Subsequent relative paths start here.
WORKDIR /build
# Copy the Maven project, wrapper and Java sources.
COPY backend/ ./
# Build the JAR after the separate verification job has tested it.
RUN sh mvnw -B -ntp -DskipTests package

# Use the Java runtime for the final stage.
FROM eclipse-temurin:21-jre-jammy@sha256:c49679030e6d840bd2ec87f6f0fe4bef44f788db4b80128c2b09f71563aa1a7f
# Start the application from its own directory.
WORKDIR /app
# Rename the built versioned archive to a stable name.
COPY --from=build /build/target/platform-*.jar platform.jar
# Docker initializes an empty named volume with this private, writable directory.
RUN mkdir /app/photos && chown 10001:10001 /app/photos && chmod 700 /app/photos
# Select the user and group by numeric ID.
USER 10001:10001
# Run Java directly with a 384 MiB heap limit.
ENTRYPOINT ["java", "-Xmx384m", "-jar", "/app/platform.jar"]
