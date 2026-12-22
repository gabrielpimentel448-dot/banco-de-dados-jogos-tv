#!/usr/bin/env bash
set -euo pipefail

LOCAL_IP="$(ip route get 1.1.1.1 2>/dev/null | awk '{for(i=1;i<=NF;i++) if($i=="src") print $(i+1)}' | head -n1 || true)"
[ -z "$LOCAL_IP" ] && LOCAL_IP="127.0.0.1"

echo "=========================================="
echo "  Dados Games v1.0 — Termux Server (WAL)"
echo "=========================================="
echo "  IP Local na rede Wi-Fi : $LOCAL_IP"
echo "  WebSocket Binário DGM1 : ws://$LOCAL_IP:8770/ws/dados-games"
echo "  Token padrão           : dados-games-tv40"
echo "  App Web Dados Games    : http://$LOCAL_IP:8081/dados-games-app.html"
echo "=========================================="

python3 -m http.server 8081 --directory public &
PID_HTTP=$!
python3 server_python/dados_games_binary_server.py --host 0.0.0.0 --port 8770 --db ./dados_games.db &
PID_WS=$!

trap 'kill $PID_HTTP $PID_WS 2>/dev/null || true' EXIT INT TERM
wait
