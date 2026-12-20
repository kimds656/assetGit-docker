# asset-cms 화면 이미지: 정적 파일을 Nginx 가 주고 /api 를 서버로 넘긴다.
# 내부망: --build-arg REGISTRY=<사내 미러>/  --build-arg NPM_REGISTRY=<사내 npm 미러 주소>
ARG REGISTRY=
FROM ${REGISTRY}node:24-bookworm-slim AS build
ARG NPM_REGISTRY=
WORKDIR /src
COPY package.json package-lock.json ./
RUN if [ -n "$NPM_REGISTRY" ]; then npm config set registry "$NPM_REGISTRY"; fi && npm ci --no-audit --no-fund
COPY . .
RUN npm run build

FROM ${REGISTRY}nginx:1.27-alpine
COPY docker/nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /src/dist /usr/share/nginx/html
EXPOSE 80
HEALTHCHECK --interval=30s --timeout=5s CMD wget -qO- http://127.0.0.1/healthz >/dev/null 2>&1 || exit 1
