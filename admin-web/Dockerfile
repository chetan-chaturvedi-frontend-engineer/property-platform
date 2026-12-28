# syntax=docker/dockerfile:1
# Not alpine: Rollup fails there on arm64 ("Code is nested too deeply").
FROM node:22-slim AS build
WORKDIR /build
COPY package.json package-lock.json ./
RUN npm ci
COPY . .
# Compiled into the public bundle, so never pass secrets. /api/v1 = same origin, proxied by nginx.
ARG VITE_API_BASE_URL=/api/v1
ARG VITE_APP_ENV=production
ENV VITE_API_BASE_URL=$VITE_API_BASE_URL VITE_APP_ENV=$VITE_APP_ENV
RUN npm run build

FROM nginx:1.28-alpine
COPY nginx/default.conf /etc/nginx/conf.d/default.conf
COPY --from=build /build/dist /usr/share/nginx/html
EXPOSE 80
