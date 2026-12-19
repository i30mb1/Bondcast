#!/bin/bash
# entry.sh <сервер> <аргументы стенда…>; сервер: now | irlrec | bonded | bonded-<LOSSMAXTTL> | bonded@<допуск, мс>
set -u
server=$1; shift
# srs.conf берём рабочий, только без перепаковки в RTMP: в потоке нет настоящего видео
sed 's/srt_to_rtmp on;/srt_to_rtmp off;/' /srs.conf > /tmp/srs.conf
pub='#!::r=live/t,m=publish'; play='#!::r=live/t,m=request'; playPort=10080; srs=srs; port=10080
case $server in
  now|irlrec) ;;
  bonded|bonded-*|bonded@*) srs=srs_bonded; port=10081; export SRS_SRTLA_LISTEN=10081
       case $server in
         bonded-*) export SRS_SRTLA_LOSSMAXTTL=${server#bonded-} ;;
         bonded@*) export SRS_SRTLA_REORDER_MS=${server#bonded@} ;;
       esac ;;
  *) echo "неизвестный сервер $server"; exit 64 ;;
esac
(cd /usr/local/srs && ./objs/$srs -c /tmp/srs.conf > /tmp/server.log 2>&1) &
sleep 1
case $server in
  now) srtla_rec_belabox 5000 127.0.0.1 $port > /tmp/rec.log 2>&1 & ;;
  *) srtla_rec_irl --srtla_port 5000 --srt_hostname 127.0.0.1 --srt_port $port > /tmp/rec.log 2>&1 & ;;
esac
sleep 2
java -cp '/libs/*' n7.srtla.stand.StandKt server=$server pub="$pub" play="$play" playPort=$playPort "$@"
code=$?
if [ $code -ne 0 ]; then tail -n 15 /tmp/server.log /tmp/rec.log; fi
exit $code
