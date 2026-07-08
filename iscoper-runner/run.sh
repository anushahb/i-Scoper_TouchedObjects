#!/bin/bash
# ─────────────────────────────────────────────────────────────
#  iScoper Dev Tools — run.sh
#  Starts the pipeline runner and opens the browser.
# ─────────────────────────────────────────────────────────────

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
JAR="$SCRIPT_DIR/iscoper-runner.jar"
PORT=9090
URL="http://localhost:$PORT"

if [ ! -f "$JAR" ]; then
  echo "  ✗  iscoper-runner.jar not found in $SCRIPT_DIR"
  echo "     Make sure you placed the JAR next to this script."
  exit 1
fi

# Kill any existing process on the port
PID=$(lsof -ti tcp:$PORT 2>/dev/null)
if [ -n "$PID" ]; then
  echo "  Stopping previous instance (PID $PID)..."
  kill -9 "$PID" 2>/dev/null
  sleep 1
fi

echo ""
echo "  iScoper Dev Tools"
echo "  ─────────────────"
echo "  Starting runner on $URL ..."
echo "  Press Ctrl+C to stop."
echo ""

# Open browser after a short delay
(sleep 3 && open "$URL") &

# Start the runner
exec java -jar "$JAR"
