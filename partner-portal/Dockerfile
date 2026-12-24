FROM node:22-alpine AS builder
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci
COPY . .
RUN npm run build

FROM nginx:1.28-alpine AS frontend
COPY deploy/nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=builder /app/dist/client/ /usr/share/nginx/html/
EXPOSE 80
HEALTHCHECK --interval=30s --timeout=3s --start-period=10s --retries=3 CMD wget -q -O /dev/null http://127.0.0.1/ || exit 1

FROM frontend AS e2e
RUN apk add --no-cache openssl \
    && openssl req -x509 -newkey rsa:2048 -nodes -days 7 -subj /CN=localhost \
        -addext subjectAltName=DNS:localhost,IP:127.0.0.1 \
        -keyout /etc/nginx/e2e.key -out /etc/nginx/e2e.crt \
    && sed -i '/listen 80;/a\    listen 443 ssl;\n    ssl_certificate /etc/nginx/e2e.crt;\n    ssl_certificate_key /etc/nginx/e2e.key;' /etc/nginx/conf.d/default.conf
EXPOSE 443

FROM frontend AS production
