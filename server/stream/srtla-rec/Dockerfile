FROM ubuntu:24.04 AS build
RUN apt-get update && apt-get install -y --no-install-recommends \
    git ca-certificates build-essential cmake libspdlog-dev && rm -rf /var/lib/apt/lists/*
# Коммиты зафиксированы (а не master/main) - иначе апстрим в любой момент молча
# меняет то, что реально соберётся в образ.
RUN git clone -q https://github.com/p-ranav/argparse /argparse && \
    git -C /argparse checkout -q 9550b0a88c85120a0bf456af935eed2956c73340 && \
    cmake -S /argparse -B /argparse/b -DARGPARSE_BUILD_TESTS=OFF && cmake --install /argparse/b
RUN git clone -q https://github.com/irlserver/srtla /srtla && \
    git -C /srtla checkout -q 877dc16e36d3fef421f9cffd345b54a526020732 && \
    cmake -S /srtla -B /srtla/b -DCMAKE_BUILD_TYPE=Release && cmake --build /srtla/b -j"$(nproc)"

FROM ubuntu:24.04
RUN apt-get update && apt-get install -y --no-install-recommends libspdlog1.12 && rm -rf /var/lib/apt/lists/*
COPY --from=build /srtla/b/srtla_rec /usr/local/bin/srtla_rec
EXPOSE 5000/udp
ENTRYPOINT ["srtla_rec"]
CMD ["--srtla_port", "5000", "--srt_hostname", "srs", "--srt_port", "10081"]
