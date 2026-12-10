#!/usr/bin/env bash
set -euo pipefail
out="${1:?fixture destination required}"
mkdir -p "$out"
cd "$out"
base='https://huggingface.co/ai-babai/gigaam-v4-onnx/resolve/d39e2a200f596315acef7003d246b65a73e9a327/ctc-e2e'
for blob in model.int8.onnx tokens.txt; do
  curl -fsSL --retry 3 --max-time 180 "$base/$blob" -o "$blob"
done
sha256sum -c <<'DIGEST'
0f61ec8ca69517cb68e24531c5000053b80ab84cf7071cc294571edfae493462  model.int8.onnx
c6a37fab667d53c37e66835c90083808daa116c3993c5e93ce518b5a3896de6e  tokens.txt
DIGEST
printf '%s' 'd39e2a200f596315acef7003d246b65a73e9a327' > verified-v4
espeak-ng -v ru -s 140 -w russian.wav 'Открой приложение. Построй маршрут до Вологодской улицы одиннадцать.'
ffmpeg -v error -y -i russian.wav -ar 16000 -ac 1 -f s16le russian.pcm
