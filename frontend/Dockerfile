# PulseOps web UI — a static build served by unprivileged nginx, which also proxies
# /api and /otlp to the backend so the browser and agents see a single origin.
# Build context: the frontend/ directory (see deployment/docker-compose.yml).

FROM node:25-alpine AS build
WORKDIR /src
COPY package.json package-lock.json ./
RUN --mount=type=cache,target=/root/.npm npm ci --no-audit --no-fund
COPY . .
# Type-checks, then bundles into dist/.
RUN npm run build

# "stable" tracks the current stable nginx line, so rebuilds pick up its security fixes.
FROM nginxinc/nginx-unprivileged:stable-alpine
# Templates are rendered by the image's entrypoint (only variables set in the environment
# are substituted, so nginx's own $variables are left alone).
COPY nginx/default.conf.template /etc/nginx/templates/default.conf.template
COPY nginx/security-headers.conf /etc/nginx/snippets/security-headers.conf
COPY --from=build /src/dist /usr/share/nginx/html
# Where the backend is reachable inside the container network.
ENV PULSEOPS_BACKEND_UPSTREAM=backend:8080
# Address range of a reverse proxy in front of this container whose X-Forwarded-For
# may be trusted (for example the TLS terminator). The default trusts nothing external.
ENV PULSEOPS_TRUSTED_PROXY=127.0.0.1/32
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=3s --retries=3 \
  CMD wget -q -O /dev/null http://127.0.0.1:8080/ || exit 1
