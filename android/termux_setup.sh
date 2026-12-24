#!/usr/bin/env bash
set -u

cd "$(dirname "$0")/.." || exit 1

echo "[1/3] Termux paketleri kontrol ediliyor..."
if command -v pkg >/dev/null 2>&1; then
  command -v python3 >/dev/null 2>&1 || yes | pkg install -y python || yes | pkg install python
  command -v adb >/dev/null 2>&1 || yes | pkg install -y android-tools 2>/dev/null || yes | pkg install android-tools 2>/dev/null || true
  python3 -c "import PIL" 2>/dev/null || yes | pkg install -y python-pillow 2>/dev/null || yes | pkg install python-pillow 2>/dev/null || true
  python3 -c "import httpx" 2>/dev/null || yes | pkg install -y python-httpx 2>/dev/null || true
fi

echo "[2/3] Eski sunucu varsa kapatılıyor..."
pkill -f "^[^ ]*python[^ ]* android/bridge\.py" 2>/dev/null || true
sleep 0.3

# Termux arka planda uyutulmasın diye wake-lock al (varsa)
command -v termux-wake-lock >/dev/null 2>&1 && termux-wake-lock 2>/dev/null || true

echo "[3/3] Sunucu başlatılıyor -> http://127.0.0.1:8765"
if command -v termux-open-url >/dev/null 2>&1; then
  (sleep 1.2 && termux-open-url "http://127.0.0.1:8765" >/dev/null 2>&1 || true) &
elif command -v am >/dev/null 2>&1; then
  (sleep 1.2 && am start -a android.intent.action.VIEW -d "http://127.0.0.1:8765" >/dev/null 2>&1 || true) &
fi

exec python3 android/bridge.py "$@"
