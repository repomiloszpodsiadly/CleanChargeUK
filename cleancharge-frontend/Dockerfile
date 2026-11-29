FROM node:26.13.1-bookworm-slim AS build
WORKDIR /app
COPY package*.json ./
RUN npm install --global npm@12.2.3 && npm ci
RUN apt-get update \
    && apt-get install -y --no-install-recommends ca-certificates \
    && rm -rf /var/lib/apt/lists/*
COPY . .
RUN npm run build

FROM nginx:1.31.10-alpine3.24-slim
RUN apk add --no-cache curl
COPY nginx.conf /etc/nginx/nginx.conf
COPY --from=build /app/dist/cleancharge-frontend/browser /usr/share/nginx/html
RUN mkdir -p /var/cache/nginx /var/run-nginx \
    && chown -R 101:101 /var/cache/nginx /var/run-nginx /usr/share/nginx/html
USER 101:101
EXPOSE 3000
ENTRYPOINT ["nginx", "-g", "daemon off;"]
