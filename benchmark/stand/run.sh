#!/bin/bash
# Прогоны стенда параллельно, по одному контейнеру на прогон.
#   run.sh "now d30" "bonded d80 bw=1 abr=1" …
# Перед запуском: ./gradlew :benchmark:standLibs и docker build -t bondcast-stand benchmark/stand
set -u
export MSYS_NO_PATHCONV=1
root=$(cd "$(dirname "$0")/../.." && (pwd -W 2>/dev/null || pwd))
jobs=${JOBS:-8}
echo "сервер|сценарий|latency|abr|inputbw|повторы %|зря %|не дошло %|поздно %|битая картинка, с|кбит/с|RTT|задержка p50|p99|доли линков"
i=0
for spec in "$@"; do
  read -r server scenario rest <<< "$spec"
  # shellcheck disable=SC2086
  docker run --rm --cpus 2 -v "${LIBS:-$root/benchmark/build/stand}:/libs:ro" \
    -v "$root/server/stream/srs/srs.conf:/srs.conf:ro" \
    "${IMAGE:-bondcast-stand}" "$server" scenario="$scenario" $rest 2>&1 |
    awk -v spec="$spec" '/^RESULT/ {sub(/^RESULT\|/, ""); print; ok = 1; next} /^[AT]\|/ {print; next} {tail = tail "\n   " $0} END {if (!ok) print "СБОЙ: " spec tail}' &
  i=$((i + 1))
  if [ $((i % jobs)) -eq 0 ]; then wait; fi
done
wait
