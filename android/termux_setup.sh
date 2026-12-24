#!/usr/bin/env bash
set -u

REPO_TAR="https://codeload.github.com/hasanpro7891/freefall/tar.gz/refs/heads/main"
PORT="${FREEFALL_PORT:-8765}"

# Android arka planda Termux'u dondurmasın diye hemen wake-lock al
command -v termux-wake-lock >/dev/null 2>&1 && termux-wake-lock 2>/dev/null || true

install_termux_pkg() {
  local pkg_name="$1"
  if command -v apt-get >/dev/null 2>&1 && [ -n "${PREFIX:-}" ]; then
    DEBIAN_FRONTEND=noninteractive apt-get install -y \
      -o Dpkg::Options::="--force-confdef" \
      -o Dpkg::Options::="--force-confold" "$pkg_name" 2>/dev/null
  elif command -v pacman >/dev/null 2>&1 && [ -n "${PREFIX:-}" ]; then
    pacman -Sy --noconfirm --needed "$pkg_name" 2>/dev/null
  elif command -v pkg >/dev/null 2>&1; then
    pkg install -y "$pkg_name" </dev/null 2>/dev/null
  fi
}

echo "[1/4] Gerekli Termux paketleri kontrol ediliyor..."
if [ -n "${PREFIX:-}" ] || command -v pkg >/dev/null 2>&1; then
  if ! command -v python3 >/dev/null 2>&1 || ! command -v curl >/dev/null 2>&1; then
    command -v apt-get >/dev/null 2>&1 && apt-get update -y 2>/dev/null || true
    install_termux_pkg ca-certificates || true
    install_termux_pkg curl || true
    install_termux_pkg tar || true
    install_termux_pkg python || true
  fi
  command -v adb >/dev/null 2>&1 || install_termux_pkg android-tools || true
  python3 -c "import PIL" 2>/dev/null || install_termux_pkg python-pillow || true
fi

if ! command -v python3 >/dev/null 2>&1; then
  echo "HATA: python3 kurulamadı! Önce Termux'ta 'pkg update && pkg install python' çalıştırın."
  exit 1
fi

if [ -n "${PREFIX:-}" ] && [ -f "${PREFIX}/etc/tls/cert.pem" ]; then
  export SSL_CERT_FILE="${PREFIX}/etc/tls/cert.pem"
fi

# Script doğrudan repo içinden mi çalıştı, yoksa 'curl ... | bash' ile mi?
SCRIPT_DIR=""
if [ -n "${BASH_SOURCE[0]:-}" ] && [ -f "${BASH_SOURCE[0]}" ]; then
  SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." 2>/dev/null && pwd || true)"
fi

if [ -n "$SCRIPT_DIR" ] && [ -f "$SCRIPT_DIR/src/freefall/__init__.py" ] && [ -f "$SCRIPT_DIR/android/bridge.py" ]; then
  TARGET_DIR="$SCRIPT_DIR"
  echo "[2/4] Mevcut klasör kullanılıyor: $TARGET_DIR"
else
  TARGET_DIR="${HOME}/freefall"
  echo "[2/4] Freefall dosyaları indiriliyor -> $TARGET_DIR"
  SAVED_ENV=""
  if [ -f "${TARGET_DIR}/.env" ]; then
    SAVED_ENV="$(cat "${TARGET_DIR}/.env")"
  fi
  TMP_TAR="${HOME}/.freefall_main.tar.gz"
  rm -rf "${HOME}/freefall-main" "$TMP_TAR"
  if ! curl -fsSL "$REPO_TAR" -o "$TMP_TAR"; then
    echo "HATA: GitHub'dan dosyalar indirilemedi (internet bağlantınızı kontrol edin)."
    exit 1
  fi
  rm -rf "$TARGET_DIR"
  tar -xzf "$TMP_TAR" -C "$HOME"
  rm -f "$TMP_TAR"
  mv "${HOME}/freefall-main" "$TARGET_DIR"
  if [ -n "$SAVED_ENV" ]; then
    printf "%s\n" "$SAVED_ENV" > "${TARGET_DIR}/.env"
    chmod 600 "${TARGET_DIR}/.env" 2>/dev/null || true
  fi
fi

cd "$TARGET_DIR" || exit 1

echo "[3/4] Eski sunucu varsa kapatılıyor..."
pkill -f "^[^ ]*python[^ ]* .*android/bridge\.py" 2>/dev/null || true
pkill -f "^[^ ]*python[^ ]* android/bridge\.py" 2>/dev/null || true
sleep 0.4

echo "[4/4] Sunucu başlatılıyor ve test ediliyor..."
python3 android/bridge.py --port "$PORT" "$@" &
SERVER_PID=$!
trap 'kill "$SERVER_PID" 2>/dev/null || true' INT TERM

READY=0
for _ in 1 2 3 4 5 6 7 8 9 10; do
  if ! kill -0 "$SERVER_PID" 2>/dev/null; then
    echo "HATA: Sunucu başlatılırken kapandı!"
    wait "$SERVER_PID"
    exit 1
  fi
  if curl -fsS "http://127.0.0.1:${PORT}/api/state" >/dev/null 2>&1; then
    READY=1
    break
  fi
  sleep 0.5
done

if [ "$READY" -eq 1 ]; then
  echo ""
  echo "========================================================"
  echo " ✓ SUNUCU ÇALIŞIYOR: http://127.0.0.1:${PORT}"
  echo " ÖNEMLİ: Termux'u kapatmayın (arka planda açık kalsın)!"
  echo "========================================================"
  echo ""
  if command -v termux-open-url >/dev/null 2>&1; then
    termux-open-url "http://127.0.0.1:${PORT}" >/dev/null 2>&1 || true
  elif command -v am >/dev/null 2>&1; then
    am start -a android.intent.action.VIEW -d "http://127.0.0.1:${PORT}" >/dev/null 2>&1 || true
  fi
fi

wait "$SERVER_PID"
