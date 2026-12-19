# Стенд качества сигнала: сервер приёма, отправитель и эмулятор линков в одном контейнере.
# Портов наружу нет, рабочий server/stream не участвует. Запуск — run.sh.
FROM ubuntu:24.04 AS tools
RUN apt-get update && apt-get install -y --no-install-recommends \
    git ca-certificates build-essential cmake libssl-dev zlib1g-dev tcl libspdlog-dev && rm -rf /var/lib/apt/lists/*

# libsrt той же версии, что в srtdroid 1.10.1 на телефоне
FROM tools AS srt
RUN git clone -q --depth 1 --branch v1.5.7 https://github.com/Haivision/srt /srt && \
    cmake -S /srt -B /b -DENABLE_APPS=OFF -DENABLE_SHARED=OFF -DCMAKE_BUILD_TYPE=Release -DCMAKE_INSTALL_PREFIX=/opt/srt && \
    cmake --build /b -j4 --target install
COPY standsrt.c /
RUN gcc -O2 -I/opt/srt/include /standsrt.c -o /standsrt /opt/srt/lib/libsrt.a -lssl -lcrypto -lstdc++ -lm -lpthread

# Прежний приёмник, для сравнения («now»)
FROM tools AS belabox
RUN git clone -q https://github.com/BELABOX/srtla /s && git -C /s checkout -q 37862da3d0c13b46956efd3f88877053293d97d6 && make -C /s

FROM eclipse-temurin:21-jre-noble
RUN apt-get update && apt-get install -y --no-install-recommends libspdlog1.12 && rm -rf /var/lib/apt/lists/*
COPY --from=ossrs/srs:v6.0-r3 /usr/local/srs /usr/local/srs
COPY --from=srt /standsrt /usr/local/bin/
COPY --from=belabox /s/srtla_rec /usr/local/bin/srtla_rec_belabox
# новые SRS и приёмник — ровно те образы, что идут в работу: их собирает server/stream
COPY --from=srtla-rec:latest /usr/local/bin/srtla_rec /usr/local/bin/srtla_rec_irl
COPY --from=bondcast-srs:6.0-r3-srtla1 /usr/local/srs/objs/srs /usr/local/srs/objs/srs_bonded
COPY entry.sh /entry.sh
ENTRYPOINT ["bash", "/entry.sh"]
