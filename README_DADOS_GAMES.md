# Dados Games v1.0 — Banco de Dados Binário Ao Vivo (Celular → TV Philco 40")

Arquitetura binária de 3 camadas otimizada para **Moto G60 / Snapdragon 732G (128 GB)** sem sobrecarregar a memória ou armazenamento da TV:

1. **Camada de Transporte Ao Vivo**: WebSocket binário (`ws://<IP>:8770/ws/dados-games`, `binaryType = arraybuffer`) + `BroadcastChannel('dados_games_binary_v1')`, com autenticação por token e **offset de sequência (`uint32 seq`)** para reenvio automático de pacotes perdidos na reconexão.
2. **Protocolo Binário `DGM1` v1**: cabeçalho fixo de 24 bytes big-endian (`Magic DGM1` + `Schema` + `MsgType` + `Codec` + `Flags` + `Seq` + `Timestamp` + `PayloadLen` + `CRC32`).
3. **Motor de Disco (`SQLite WAL + BLOB`) & Compactação Lossless**:
   - **Snapshot Base (`slot_1_full`)**: Zstd nível 3 (reduz dumps em 60–85%).
   - **Auto-save / Rewind (`slot_1_delta_XX`)**: **XOR + LZ4** (< 1 ms, poucos KB) com **Double Buffering** em thread separada.
   - **Smart Media Skip**: arquivos já compactados (`.ogg`, `.ktx2`, `.mp4`, `.jpg`) são gravados em modo `RAW` sem gastar bateria.

## Como executar o servidor binário (PC ou Termux no celular)
```bash
pip install websockets zstandard lz4
python server_python/dados_games_binary_server.py
```
Abra `web_app/dados-games-app.html` no celular e `ps5-philco40-tv-standalone.html` na TV Philco 40".
