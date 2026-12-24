#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."

if command -v pkg >/dev/null 2>&1; then
  pkg update -y
  pkg install -y python python-pillow android-tools
fi

if [ ! -d ".venv" ]; then
  python3 -m venv --system-site-packages .venv
fi
# shellcheck disable=SC1091
source .venv/bin/activate

RUNTIME_DEPS=(httpx anyio certifi python-dotenv websockets python-socks msgpack)
python3 -c "import PIL" 2>/dev/null || RUNTIME_DEPS+=(pillow)

if command -v uv >/dev/null 2>&1; then
  uv pip install "${RUNTIME_DEPS[@]}"
  uv pip install --no-deps -e .
else
  pip install --upgrade pip
  pip install "${RUNTIME_DEPS[@]}"
  pip install --no-deps -e .
fi

if [ ! -f ".env" ]; then
  cat > .env <<'EOF'
# Set at least one provider API key:
# OPENROUTER_API_KEY=sk-or-...
# GEMINI_API_KEY=AIza...
# ANTHROPIC_API_KEY=sk-ant-...
# OPENAI_API_KEY=sk-...
EOF
  echo "Created .env template — add your API key to $(pwd)/.env"
fi

if ! command -v rish >/dev/null 2>&1 && command -v adb >/dev/null 2>&1; then
  adb devices | grep -q $'\tdevice$' || echo "Note: Pair Wireless ADB ('adb pair HOST:PORT && adb connect HOST:PORT') or use Shizuku rish."
fi

echo "UI ready at: http://127.0.0.1:8765"
exec python3 android/bridge.py "$@"
