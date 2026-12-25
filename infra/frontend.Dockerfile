# Build a single Angular bundle. Runtime branding comes from the same-origin API.
FROM node:24.24.0-bookworm-slim AS build
WORKDIR /build
COPY frontend/package*.json ./
RUN npm ci --no-audit --no-fund
COPY frontend/ ./
RUN npm run build

# The official image substitutes BASE_DOMAIN at startup. Dynamic public CV
# rendering joins the deployment in Phase 4 when published snapshots exist.
FROM nginx:1.30.2-alpine
COPY infra/nginx.conf.template /etc/nginx/templates/default.conf.template
COPY --from=build /build/dist/madethis/browser/ /usr/share/nginx/html/
