# This recipe builds the Angular site and prepares the local gateway.
# The build context is the project root so both frontend and infra are visible.
# Installing from the lockfile keeps package versions repeatable.
# The second stage contains Nginx and the generated browser files.
# The gateway substitutes only its configured host at startup.
# The browser loads the rest of the public identity from Spring.
# Build a single Angular bundle. Runtime branding comes from the same-origin API.
# Choose the pinned Node toolchain for compilation.
FROM node:24.24.0-bookworm-slim@sha256:57701ab7c5e907b8a28c043c4ae5dad66156fc2016bc05602f07d688cf2c0202 AS build
# Use a clean build workspace inside the image.
WORKDIR /build
# Copy package metadata first to reuse the install layer on code changes.
COPY frontend/package*.json ./
# Install exact dependencies without extra network reports.
RUN npm ci --no-audit --no-fund
# Include the Angular workspace, templates and stylesheet sources.
COPY frontend/ ./
# Compile the production browser assets.
RUN npm run build

# Only compiled code is copied into the isolated server image. No credentials are needed.
FROM node:24.24.0-bookworm-slim@sha256:57701ab7c5e907b8a28c043c4ae5dad66156fc2016bc05602f07d688cf2c0202 AS renderer
WORKDIR /app
COPY --from=build /build/dist/renderer/ /app/
USER 10001:10001
ENTRYPOINT ["node","--max-old-space-size=128","/app/server.mjs","--container"]

# The default final stage serves only static Angular files and proxies public reads.
# Use the web server as the runtime process.
FROM nginx:1.30.2-alpine@sha256:5f979dcfed4ce6461873f087e8c980d6e29b084b9e8776d9704a7e989b5f4898
# The startup script renders this file into the default virtual host.
COPY infra/nginx.conf.template /etc/nginx/templates/default.conf.template
# Copy only the compiled browser output into the public web root.
COPY --from=build /build/dist/madethis/browser/ /usr/share/nginx/html/
