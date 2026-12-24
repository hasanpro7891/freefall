#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."

echo "[1/4] Paketler kontrol ediliyor..."
if command -v pkg >/dev/null 2>&1; then
  DEBIAN_FRONTEND=noninteractive pkg update -y -o Dpkg::Options::="--force-confold" || true
  DEBIAN_FRONTEND=noninteractive pkg install -y -o Dpkg::Options::="--force-confold" git python python-pillow android-tools
fi

echo "[2/4] Python sanal ortam hazırlanıyor..."
if [ ! -d ".venv" ]; then
  python3 -m venv --system-site-packages .venv
elif [ -f ".venv/pyvenv.cfg" ] && ! grep -q "include-system-site-packages = true" ".venv/pyvenv.cfg"; then
  rm -rf .venv
  python3 -m venv --system-site-packages .venv
fi

# shellcheck disable=SC1091
source .venv/bin/activate

echo "[3/4] Bağımlılıklar kuruluyor..."
DEPS=(httpx anyio certifi python-dotenv)
python3 -c "import PIL" 2>/dev/null || DEPS+=(pillow)

if command -v uv >/dev/null 2>&1; then
  uv pip install "${DEPS[@]}"
else
  python3 -m pip install -q "${DEPS[@]}"
fi

echo "[4/4] Freefall Android sunucusu başlatılıyor -> http://127.0.0.1:8765"
pkill -f "^[^ ]*python[^ ]* android/bridge\.py" 2>/dev/null || true
sleep 0.3
if command -v termux-open-url >/dev/null 2>&1; then
  (sleep 1.5 && termux-open-url "http://127.0.0.1:8765" >/dev/null 2>&1 || true) &
elif command -v am >/dev/null 2>&1; then
  (sleep 1.5 && am start -a android.intent.action.VIEW -d "http://127.0.0.1:8765" >/dev/null 2>&1 || true) &
fi

exec python3 android/bridge.py "$@"
