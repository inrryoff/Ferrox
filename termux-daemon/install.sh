#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail

FERROX_DIR="$HOME/.ferrox"
DAEMON_SRC="$FERROX_DIR/daemon-src"
BIN_PATH="$FERROX_DIR/ferrox-termux-daemon"
TOKEN_FILE="$FERROX_DIR/daemon.token"
START_SCRIPT="$FERROX_DIR/start-daemon.sh"
LOG_FILE="$FERROX_DIR/daemon.log"
PORT="${FERROX_PORT:-8765}"

echo "[1/5] Ativando allow-external-apps = true no Termux..."
mkdir -p "$HOME/.termux" "$FERROX_DIR"
PROPS="$HOME/.termux/termux.properties"
touch "$PROPS"
if grep -q '^allow-external-apps' "$PROPS"; then
  sed -i 's/^allow-external-apps.*/allow-external-apps = true/' "$PROPS"
else
  printf '\nallow-external-apps = true\n' >> "$PROPS"
fi
if command -v termux-reload-settings >/dev/null 2>&1; then
  termux-reload-settings || true
fi

echo "[2/5] Verificando pacotes necessarios (rust, clang, pkg-config, openssl)..."
pkg update -y
pkg install -y rust clang pkg-config binutils openssl-tool

echo "[3/5] Gerando token Bearer seguro em $TOKEN_FILE..."
if [ ! -s "$TOKEN_FILE" ]; then
  if command -v openssl >/dev/null 2>&1; then
    openssl rand -hex 32 > "$TOKEN_FILE"
  else
    head -c 32 /dev/urandom | od -An -tx1 | tr -d ' \n' > "$TOKEN_FILE"
    echo "" >> "$TOKEN_FILE"
  fi
fi
chmod 600 "$TOKEN_FILE"

echo "[4/5] Compilando ferrox-termux-daemon em Rust..."
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
if [ -f "$SCRIPT_DIR/Cargo.toml" ] && [ -f "$SCRIPT_DIR/src/main.rs" ]; then
  rm -rf "$DAEMON_SRC"
  mkdir -p "$DAEMON_SRC/src"
  cp "$SCRIPT_DIR/Cargo.toml" "$DAEMON_SRC/Cargo.toml"
  cp "$SCRIPT_DIR/src/main.rs" "$DAEMON_SRC/src/main.rs"
fi

if [ ! -f "$DAEMON_SRC/Cargo.toml" ]; then
  echo "Erro: pasta termux-daemon/ (Cargo.toml + src/main.rs) nao encontrada."
  echo "Copie a pasta termux-daemon do projeto Ferrox e rode: bash termux-daemon/install.sh"
  exit 1
fi

(cd "$DAEMON_SRC" && cargo build --release)
cp "$DAEMON_SRC/target/release/ferrox-termux-daemon" "$BIN_PATH"
chmod 700 "$BIN_PATH"

cat > "$START_SCRIPT" <<EOF
#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail
export FERROX_PORT="\${1:-$PORT}"
export FERROX_TOKEN="\$(cat "$TOKEN_FILE" 2>/dev/null || true)"
if [ -z "\$FERROX_TOKEN" ]; then
  echo "Token ausente em $TOKEN_FILE" >&2
  exit 1
fi
if pgrep -f "ferrox-termux-daemon" >/dev/null 2>&1; then
  exit 0
fi
nohup "$BIN_PATH" >> "$LOG_FILE" 2>&1 &
EOF
chmod 700 "$START_SCRIPT"

echo "[5/5] Iniciando daemon em background (127.0.0.1:$PORT)..."
pkill -f "ferrox-termux-daemon" >/dev/null 2>&1 || true
bash "$START_SCRIPT" "$PORT"
sleep 1

echo ""
echo "=========================================================="
echo " Ferrox Live Terminal Daemon instalado e ativo!"
echo " Endereco: http://127.0.0.1:$PORT"
echo " Token Bearer (cole em Ferrox -> Term -> Conectar ao Termux):"
command cat "$TOKEN_FILE"
echo "=========================================================="
