# Dados Games v1.0 — Banco de Dados Binário Ao Vivo (Moto G60 ↔ TV Philco 40")

Compatível com **Termux (Android)**, **GitHub** e **Google AI Studio Build** (React + Vite + TypeScript).

## 1. Extrair e rodar no Termux (Moto G60)
```bash
unzip Dados_Games_v1.0_Termux_GitHub.zip -d dados-games
cd dados-games
chmod +x *.sh
./termux_setup.sh
./start_termux.sh
```

## 2. Enviar para o GitHub direto pelo Termux
```bash
./push_to_github.sh https://github.com/gabrielpimentel448-dot/banco-de-dados-jogos-tv
```
*(Se o GitHub pedir senha via HTTPS, cole seu Personal Access Token — PAT.)*

## 3. Arquitetura
- **Protocolo binário `DGM1` v1:** cabeçalho fixo de 24 bytes big-endian (`>4sBBBBIIII`) + CRC32 + sequência `uint32` para reconexão sem perda.
- **Motor de disco:** SQLite em modo **WAL + BLOB** com cache travado em ~4 MB de RAM (`PRAGMA cache_size=-4096`).
- **Compressão sem perdas:** Snapshot Base (`Zstd` nível 3), Auto-Save / Rewind (`XOR + LZ4` com Double Buffering em thread separada) e skip automático (`RAW`) para mídias já compactadas.
- `public/dados-games-app.html` — Interface móvel completa.
- `server_python/` — Servidor WebSocket binário (`dados_games_binary_server.py`) + testes (`test_dados_games.py`).
- `android_app_kotlin/` — Classes nativas Android 11 Kotlin (`DadosGamesProtocol.kt`, `DadosGamesWalStore.kt`, `DadosGamesLiveBridge.kt`).
