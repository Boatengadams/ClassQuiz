# syntax=docker/dockerfile:1
# ClassQuiz "web" service on Railway: build the Preact app, then serve it with Caddy, which also proxies /api to
# the backend over Railway's private network. Build context: Frontend/ (Railway root directory), with
# RAILWAY_DOCKERFILE_PATH=deploy/railway/Dockerfile. Setup: deploy/railway/README.md on branch backend.

FROM node:22-alpine AS build
WORKDIR /src
RUN npm install --global pnpm@10
COPY package.json pnpm-lock.yaml ./
RUN pnpm install --frozen-lockfile
COPY . .
RUN pnpm build

FROM caddy:2-alpine
COPY deploy/railway/Caddyfile /etc/caddy/Caddyfile
COPY --from=build /src/dist /srv/frontend
