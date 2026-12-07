#!/usr/bin/env bash
# Renders the master:  ./render.sh <NN> en        (a copy of the EventConductor video pipeline, adapted:
# repo root = ai-baton, English only; the Baton compose stack must be running — see chapters/NN/live.mjs)
#   1 tts        narration → build/chNN/en/audio (cached per sentence)
#   2 timeline   scene lengths = the narration (+ padding)
#   3 record     real terminal output + the real web page filmed frame by frame
#   4 render     HTML scenes + recorded frames → silent video
#   5 audio/srt  narration mix; .srt sidecar (not burned in)
#   6 assemble   → $OUT/chNN-en.mp4, chNN-en.srt, chNN-thumb.png, chNN-youtube.md
# Env: OUT (default build/out), SKIP_RECORD=1 (reuse frames), ONLY=scene,… (record some scenes), TOOLS (TTS venv dir).
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"; cd "$here"
ch="${1:?chapter, e.g. 01}"; lang="${2:-en}"
[ "$lang" = en ] || { echo "English only"; exit 1; }
TOOLS="${TOOLS:-$here/build/tools}"; OUT="${OUT:-$here/build/out}"
PYV="$TOOLS/venv/bin/python"; export HF_HOME="${HF_HOME:-$TOOLS/hf}"
[ -x "$PYV" ] || { echo "no TTS venv at $TOOLS (set TOOLS)"; exit 1; }
b="build/ch$ch/$lang"; mkdir -p "$b" "$OUT"
cfg() { node -e "const s=JSON.parse(require('fs').readFileSync('chapters/$ch/script.json','utf8')); const v=($1); if (v!=null) console.log(v)"; }

echo "== 1 tts"
"$PYV" -I scripts/tts.py "chapters/$ch/script.json" "$lang" "$b/audio" 2>&1 | grep -vE 'Warning|warn|^\s*$|WeightNorm|dropout' || true
echo "== 2 timeline"
node scripts/timeline.mjs "chapters/$ch/script.json" "$b/audio/timing.json" "$b/timeline.json"
echo "== 3 record"
if [ -z "${SKIP_RECORD:-}" ]; then
  app=$(cfg s.app)   # optional: an app to start first (scripts/app.sh); Baton chapters film the running compose stack
  if [ -n "$app" ]; then trap 'scripts/app.sh stop >/dev/null 2>&1 || true' EXIT; scripts/app.sh start "$app"; fi
  node scripts/record-live.mjs "$ch" "$lang"
  if [ -n "$app" ]; then scripts/app.sh stop; trap - EXIT; fi
fi
echo "== 4 render"
node scripts/render-video.mjs "$ch" "$lang"
echo "== 5 audio + subtitles"
"$PYV" -I scripts/mix.py "$b/timeline.json" "$b/audio" "$b/narration.wav"
node scripts/srt.mjs "$ch" "$lang"
echo "== 6 assemble"
scripts/assemble.sh "$ch" "$lang" "$OUT"
node scripts/render-video.mjs "$ch" "$lang" --thumb >/dev/null
ffmpeg -y -loglevel error -i "build/ch$ch/thumb-$lang.png" -vf scale=1280:720 "$OUT/ch$ch-thumb.png"
node scripts/youtube.mjs "$ch" "$OUT"
echo "done: $OUT/ch$ch-$lang.mp4"
