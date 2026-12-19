# SRS со вторым SRT-портом для бондинга. Сам SRS и его образ — штатные, меняется только бинарник.
#
# Пакеты с разных сетей приходят не по порядку. Обычный libsrt считает такой пакет потерянным и
# переспрашивает: на стенде (benchmark/stand) это 70-85 % лишнего трафика и 8-14 с битой картинки из 32.
# Форк irlserver/srt умеет ждать опоздавших, srtla.patch включает это на отдельном порту (SRS_SRTLA_LISTEN).
# Прямой SRT на 10080 работает по-прежнему: там перестановка — признак настоящей потери.
#
# publish-release.patch: телефон переподключился, пока SRS ещё закрывал зрителей прошлого эфира, —
# штатный SRS отказывал и навсегда оставлял имя потока занятым, до перезапуска сервера.
FROM ubuntu:20.04 AS build
RUN apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
    git ca-certificates build-essential automake cmake tcl pkg-config patch unzip libssl-dev zlib1g-dev && \
    rm -rf /var/lib/apt/lists/*
# Коммиты зафиксированы. Форк стоит на libsrt 1.5.6, исправления безопасности 1.5.7 вливаем сами:
# порты 5000 и 10080 у стримера открыты в интернет.
COPY libsrt-1.5.7.patch srtla.patch publish-release.patch /
RUN git clone -q --depth 1 --branch v6.0-r3 https://github.com/ossrs/srs /srs && \
    git clone -q https://github.com/irlserver/srt /irlsrt && cd /irlsrt && \
    git checkout -q 164d51bb24e258285d1a99c881b55af7e9a94894 && \
    git fetch -q https://github.com/Haivision/srt v1.5.7 && \
    test "$(git rev-parse 'FETCH_HEAD^{commit}')" = 899348d8318eb9a3c5a5b6ec43c4a1114288773a && \
    git -c user.name=build -c user.email=build@localhost merge -q --no-edit FETCH_HEAD && \
    git apply /libsrt-1.5.7.patch && \
    rm -rf /srs/trunk/3rdparty/srt-1-fit .git && mv /irlsrt /srs/trunk/3rdparty/srt-1-fit && \
    git -C /srs apply /srtla.patch /publish-release.patch
# WebRTC и GB28181 стек не использует, без них не нужны ffmpeg и opus — сборка в разы короче
RUN cd /srs/trunk && \
    ./configure --srt=on --h265=on --rtc=off --gb28181=off --ffmpeg-fit=off --sanitizer=off --jobs=$(nproc) && \
    make && strip objs/srs

FROM ossrs/srs:v6.0-r3
COPY --from=build /srs/trunk/objs/srs /usr/local/srs/objs/srs
ENV SRS_SRTLA_LISTEN=10081
