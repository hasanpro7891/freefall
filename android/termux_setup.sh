#!/usr/bin/env bash
set -u

main() {
  local REPO_URL="https://github.com/hasanpro7891/freefall.git"
  local REPO_TAR="https://codeload.github.com/hasanpro7891/freefall/tar.gz/refs/heads/main"
  local PORT="${FREEFALL_PORT:-8765}"

  command -v termux-wake-lock >/dev/null 2>&1 && termux-wake-lock </dev/null 2>/dev/null || true

  echo "[1/3] Termux paketleri hazırlanıyor..."
  if [ -n "${PREFIX:-}" ] || command -v pkg >/dev/null 2>&1; then
    if ! command -v python3 >/dev/null 2>&1; then
      DEBIAN_FRONTEND=noninteractive pkg update -y </dev/null || true
      DEBIAN_FRONTEND=noninteractive pkg install -y python </dev/null || apt-get install -y python </dev/null
    fi
    command -v adb >/dev/null 2>&1 || DEBIAN_FRONTEND=noninteractive pkg install -y android-tools </dev/null 2>/dev/null || true
    python3 -c "import PIL" </dev/null 2>/dev/null || DEBIAN_FRONTEND=noninteractive pkg install -y python-pillow </dev/null 2>/dev/null || true
  fi

  if ! command -v python3 >/dev/null 2>&1; then
    echo "HATA: Python kurulamadı! Termux'ta önce 'pkg update && pkg install python' yazın."
    exit 1
  fi

  if [ -n "${PREFIX:-}" ] && [ -f "${PREFIX}/etc/tls/cert.pem" ]; then
    export SSL_CERT_FILE="${PREFIX}/etc/tls/cert.pem"
  fi

  local SCRIPT_DIR=""
  if [ -n "${BASH_SOURCE[0]:-}" ] && [ -f "${BASH_SOURCE[0]}" ]; then
    SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." 2>/dev/null && pwd || true)"
  fi

  local TARGET_DIR=""
  if [ -n "$SCRIPT_DIR" ] && [ -f "$SCRIPT_DIR/src/freefall/__init__.py" ] && [ -f "$SCRIPT_DIR/android/bridge.py" ]; then
    TARGET_DIR="$SCRIPT_DIR"
    echo "[2/3] Klasör hazır: $TARGET_DIR"
  else
    TARGET_DIR="${HOME}/freefall"
    echo "[2/3] Freefall indiriliyor -> $TARGET_DIR"
    rm -rf "$TARGET_DIR" "${HOME}/freefall-main"
    if command -v git >/dev/null 2>&1; then
      git clone --depth 1 "$REPO_URL" "$TARGET_DIR" </dev/null
    elif command -v curl >/dev/null 2>&1; then
      curl -fsSL "$REPO_TAR" -o "${HOME}/.ff.tar.gz" </dev/null && tar -xzf "${HOME}/.ff.tar.gz" -C "$HOME" && rm -f "${HOME}/.ff.tar.gz" && mv "${HOME}/freefall-main" "$TARGET_DIR"
    else
      python3 - "$REPO_TAR" "$HOME" <<'PY'
import io, os, sys, tarfile, urllib.request
raw = urllib.request.urlopen(sys.argv[1], timeout=30).read()
tarfile.open(fileobj=io.BytesIO(raw), mode="r:gz").extractall(sys.argv[2])
os.rename(os.path.join(sys.argv[2], "freefall-main"), os.path.join(sys.argv[2], "freefall"))
PY
    fi
  fi

  if [ ! -f "$TARGET_DIR/android/bridge.py" ]; then
    echo "HATA: Freefall dosyaları indirilemedi!"
    exit 1
  fi

  cd "$TARGET_DIR" || exit 1

  echo "[3/3] Freefall başlatılıyor..."
  pkill -f "^[^ ]*python[^ ]* .*android/bridge\.py" 2>/dev/null || true
  pkill -f "^[^ ]*python[^ ]* android/bridge\.py" 2>/dev/null || true
  sleep 0.3

  exec python3 android/bridge.py --port "$PORT" --open-browser "$@"
}

main "$@"
