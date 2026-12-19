FROM node:20-alpine
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --omit=dev
COPY server.js logger.js scene-switcher.js srt-health.js net-check.js telemetry.js ./
COPY public ./public
EXPOSE 8081
CMD ["node", "server.js"]
