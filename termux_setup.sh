#!/usr/bin/env bash
set -euo pipefail

echo "=========================================="
echo "  Setup Termux — Dados Games v1.0"
echo "=========================================="

if command -v pkg >/dev/null 2>&1; then
  pkg update -y
  pkg install -y git python nodejs-lts unzip openssh
else
  echo "[i] Ambiente Linux padrão detectado (sem pkg)."
fi

python3 -m pip install --upgrade pip >/dev/null 2>&1 || true
pip install --upgrade websockets zstandard lz4 || true

chmod +x ./*.sh 2>/dev/null || true
echo "[OK] Ambiente Termux pronto! Execute ./start_termux.sh ou ./push_to_github.sh"
