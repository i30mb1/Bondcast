FROM node:20-alpine
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --omit=dev
COPY server.js logger.js scene-switcher.js srt-health.js net-check.js telemetry.js bondcast-link.js \
     obs-picture.js obs-picture-rules.js obs-encoder-file.js stream-fps.js uplink-check.js own-page.js receiver.js enhance-obs.js \
     obs-link.js obs-remote.js obs-camera.js obs-cover.js ./
COPY now.js now-obs.js soon.js obs-call.js air.js keeper.js phone-feed.js outside.js memory.js host-dial.js update.js ./
COPY public ./public
EXPOSE 8081
CMD ["node", "server.js"]
