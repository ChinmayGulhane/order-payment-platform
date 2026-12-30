FROM node:24-alpine AS build
WORKDIR /src
COPY web/package.json web/package-lock.json ./
RUN npm ci --ignore-scripts --no-audit --no-fund
COPY web/ ./
RUN npm run build

FROM nginx:1.30.9-alpine
COPY infra/nginx/default.conf /etc/nginx/conf.d/default.conf
COPY --from=build /src/dist /usr/share/nginx/html
# Runs without root: port 8443 needs no privileges, and these are the only paths Nginx writes to.
RUN sed -i -e "s#^pid .*#pid /tmp/nginx.pid;#" -e "/^user /d" /etc/nginx/nginx.conf \
 && chown -R nginx:nginx /var/cache/nginx
USER nginx
EXPOSE 8443
HEALTHCHECK --interval=10s --timeout=3s CMD wget -q --no-check-certificate -O /dev/null https://127.0.0.1:8443/ || exit 1
