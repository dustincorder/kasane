#!/usr/bin/env bash
# Records a real Automix transition through a private virtual sink, never the user's output.
# Usage: scripts/record-automix-isolated.sh "<query A>" "<query B>" [fadeSec] [leadSec]
# Aborts (and plays nothing audible) unless every mpv stream is confirmed on the private sink.
set -u
SINK=kasane_rec; OUT=/tmp/kasane-rec.wav; GO=/tmp/kasane-rec-go
DEFAULT_BEFORE=$(pactl get-default-sink)
cleanup() { [ -n "${PAREC:-}" ] && kill "$PAREC" 2>/dev/null; [ -n "${MOD:-}" ] && pactl unload-module "$MOD" 2>/dev/null; pkill -f 'automix-record' 2>/dev/null; rm -f "$GO"; }
trap cleanup EXIT
MOD=$(pactl load-module module-null-sink sink_name=$SINK sink_properties=device.description=KasaneRecording) || exit 1
[ "$(pactl get-default-sink)" = "$DEFAULT_BEFORE" ] || { echo "ABORT: default sink changed"; exit 3; }
SINK_ID=$(pactl list short sinks | awk -v s=$SINK '$2==s{print $1}')
# 1) routing probe with a MUTED mpv: nothing can be heard even if the routing were wrong
mpv --no-video --mute=yes --ao=pulse --audio-device=pulse/$SINK --audio-client-name=kasane-route-probe --length=6 'av://lavfi:sine=frequency=440:duration=6' >/dev/null 2>&1 &
PROBE=$!; sleep 2
ROUTE=$(pactl list sink-inputs | awk '/Sink Input #/{id=$3} /Sink: /{sink=$2} /application.name|node.name/ && /kasane-route-probe/{print sink}' | head -1)
kill $PROBE 2>/dev/null
[ "$ROUTE" = "$SINK_ID" ] || { echo "ABORT: probe stream is on sink '$ROUTE', expected $SINK_ID — isolation NOT confirmed, nothing was played"; exit 4; }
echo "routing probe confirmed on sink $SINK_ID"
rm -f "$GO"; parec -d $SINK.monitor --file-format=wav "$OUT" >/dev/null 2>&1 & PAREC=$!
( cd "$(dirname "$0")/../android" && KASANE_REC_OUTPUT=pulse@pulse/$SINK KASANE_REC_GO=$GO ./gradlew :desktop:run -PkasaneChannel=nightly --args="--automix-record '$1' '$2' ${3:-8} ${4:-75}" --console=plain -q > /tmp/kasane-rec.log 2>&1 ) &
APP=$!
# 2) the app starts muted; every mpv stream must be on the private sink before we release the go-file
for i in $(seq 1 120); do
  sleep 1
  grep -q 'waiting for' /tmp/kasane-rec.log 2>/dev/null && break
done
INPUTS=$(pactl list sink-inputs | awk '/Sink Input #/{id=$3} /Sink: /{sink=$2} /application.name = "mpv"|application.process.binary = "mpv"/{print sink}')
[ -n "$INPUTS" ] && [ "$(echo "$INPUTS" | sort -u)" = "$SINK_ID" ] || { echo "ABORT: mpv streams on sinks [$INPUTS], expected only $SINK_ID — nothing was audible (app is muted)"; exit 5; }
echo "all mpv streams confirmed on sink $SINK_ID; releasing"
touch "$GO"; wait $APP
kill $PAREC 2>/dev/null; PAREC=
grep 'rec:' /tmp/kasane-rec.log | cut -c1-300
echo "recording: $OUT"
