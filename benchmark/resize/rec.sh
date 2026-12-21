# Запись эфира со своего SRS: $1 — метка, $2 — секунд. Файл TS и журнал прихода.
cd "$(dirname "$0")"; export MSYS_NO_PATHCONV=1 PYTHONIOENCODING=utf8
mkdir -p runs/$1
timeout $(( $2 + 5 )) ffmpeg -hide_banner -loglevel error -t $2 -i "srt://127.0.0.1:22080?streamid=#!::r=live/rsz,m=request&latency=200000" -map 0 -c copy -copyinkf -copyts -muxdelay 0 -muxpreload 0 -max_interleave_delta 0 -flush_packets 1 -f mpegts pipe:1 2> runs/$1/ff.log | python -X utf8 rx.py runs/$1/rec.ts runs/$1/arr.txt
