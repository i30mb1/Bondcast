FROM node:20-alpine
# Подготовка мемов (memes-convert.js): в пакете и ffprobe, и libwebp, и libvpx.
RUN apk add --no-cache ffmpeg
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --omit=dev
COPY server.js logger.js scene-switcher.js srt-health.js net-check.js telemetry.js bondcast-link.js \
     obs-picture.js obs-picture-rules.js obs-encoder-file.js stream-fps.js uplink-check.js own-page.js receiver.js enhance-obs.js \
     obs-link.js obs-remote.js obs-camera.js obs-cover.js ./
COPY now.js now-obs.js soon.js obs-call.js air.js keeper.js phone-feed.js outside.js memory.js host-dial.js update.js ./
COPY memes.js memes-match.js memes-convert.js memes-upload.js memes-remote.js json-file.js stage-shot.js ./
COPY door.js door.html ./
COPY rewards.js rewards-phones.js rewards-transfer.js rewards-rules.js rewards-image.js rewards-remote.js rewards-desk.js ./
COPY phone-line.js phone-remote.js donations.js ./
COPY twitch-login.js twitch-helix.js twitch-rewards.js twitch-votes.js ./
COPY voice.js build-context.js ./
COPY public ./public
EXPOSE 8081 8791
CMD ["node", "server.js"]
