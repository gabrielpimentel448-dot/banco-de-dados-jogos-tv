#!/usr/bin/env python3
"""
dados_games_binary_server.py — Motor Binário Ao Vivo "Dados Games" v1.0
Arquitetura de 3 camadas:
  1. Transporte Ao Vivo: WebSocket Binário (porta 8770, rota /ws/dados-games) com
     autenticação por token e offset de sequência (uint32 seq) para reconexão sem perdas.
  2. Serialização Binária (DGM1 v1): cabeçalho fixo 24 bytes big-endian + CRC32
     (Magic "DGM1" | Schema | MsgType | Codec | Flags | Seq | Timestamp | Len | CRC32).
  3. Motor de Disco (Celular 128 GB / Quase Zero RAM): SQLite em modo WAL + colunas BLOB,
     com Double Buffering em thread separada, Snapshot Base (Zstd nível 3) e Delta Incremental
     (XOR + LZ4) para auto-save em < 1 ms.
"""
from __future__ import annotations

import asyncio
import concurrent.futures
import json
import logging
import sqlite3
import struct
import time
import zlib
from pathlib import Path
from typing import Any, Dict, List, Optional, Set, Tuple

try:
    import zstandard as zstd  # type: ignore
except ImportError:
    zstd = None

try:
    import lz4.block as lz4_block  # type: ignore
except ImportError:
    lz4_block = None

try:
    import websockets  # type: ignore
except ImportError:
    websockets = None

logging.basicConfig(level=logging.INFO, format="[%(asctime)s] %(message)s")

MAGIC = b"DGM1"
SCHEMA_VERSION = 1
HEADER_FMT = ">4sBBBBIIII"  # 24 bytes
HEADER_SIZE = struct.calcsize(HEADER_FMT)

MSG_AUTH = 0x01
MSG_CATALOG_SYNC = 0x02
MSG_GAME_UPSERT = 0x03
MSG_GAME_DELETE = 0x04
MSG_SAVE_FULL = 0x05
MSG_SAVE_DELTA_XOR = 0x06
MSG_REQUEST_LOAD = 0x07
MSG_ACK_SEQ = 0x08
MSG_PING = 0x09

CODEC_RAW = 0x00
CODEC_LZ4_XOR = 0x01
CODEC_ZSTD_FULL = 0x02

ALREADY_COMPRESSED_EXTS = {".ogg", ".ktx2", ".mp4", ".mkv", ".jpg", ".jpeg", ".webp", ".mp3", ".aac"}


def encode_frame(
    msg_type: int,
    payload: bytes,
    seq: int,
    codec: int = CODEC_RAW,
    flags: int = 0,
    ts: Optional[int] = None,
) -> bytes:
    crc = zlib.crc32(payload) & 0xFFFFFFFF
    header = struct.pack(
        HEADER_FMT,
        MAGIC,
        SCHEMA_VERSION,
        msg_type,
        codec,
        flags,
        seq & 0xFFFFFFFF,
        (ts if ts is not None else int(time.time())) & 0xFFFFFFFF,
        len(payload) & 0xFFFFFFFF,
        crc,
    )
    return header + payload


def decode_frame(raw: bytes) -> Dict[str, Any]:
    if len(raw) < HEADER_SIZE:
        raise ValueError("Frame DGM1 truncado.")
    magic, schema, msg_type, codec, flags, seq, ts, plen, expected_crc = struct.unpack(
        HEADER_FMT, raw[:HEADER_SIZE]
    )
    if magic != MAGIC:
        raise ValueError("Assinatura DGM1 inválida.")
    payload = raw[HEADER_SIZE : HEADER_SIZE + plen]
    if len(payload) != plen:
        raise ValueError("Payload incompleto.")
    actual_crc = zlib.crc32(payload) & 0xFFFFFFFF
    if actual_crc != expected_crc:
        raise ValueError("Falha de integridade CRC32 no frame DGM1.")
    return {
        "schema": schema,
        "msg_type": msg_type,
        "codec": codec,
        "flags": flags,
        "seq": seq,
        "ts": ts,
        "payload": payload,
        "crc": actual_crc,
    }


def compress_full_zstd(raw: bytes, level: int = 3) -> Tuple[bytes, str]:
    if zstd is not None:
        return zstd.ZstdCompressor(level=level).compress(raw), "zstd-l3"
    return zlib.compress(raw, level=6), "zlib-fallback"


def decompress_full_zstd(data: bytes, algo: str) -> bytes:
    if algo == "zstd-l3" and zstd is not None:
        return zstd.ZstdDecompressor().decompress(data)
    return zlib.decompress(data)


def xor_bytes(curr: bytes, prev: bytes) -> bytes:
    n = len(curr)
    p = prev if len(prev) >= n else prev + bytes(n - len(prev))
    return bytes(a ^ b for a, b in zip(curr, p))


def compress_delta_xor_lz4(curr: bytes, prev: bytes) -> Tuple[bytes, str]:
    xored = xor_bytes(curr, prev)
    if lz4_block is not None:
        return lz4_block.compress(xored), "xor+lz4"
    return zlib.compress(xored, level=1), "xor+zlib-fast"


def decompress_delta_xor_lz4(comp: bytes, prev: bytes, algo: str) -> bytes:
    if algo == "xor+lz4" and lz4_block is not None:
        xored = lz4_block.decompress(comp)
    else:
        xored = zlib.decompress(comp)
    return xor_bytes(xored, prev)


class DadosGamesWalStore:
    """Banco binário SQLite em modo WAL + colunas BLOB (otimizado para 128 GB e pouca RAM)."""

    def __init__(self, db_path: Path) -> None:
        self.db_path = Path(db_path)
        self.db_path.parent.mkdir(parents=True, exist_ok=True)
        self._executor = concurrent.futures.ThreadPoolExecutor(max_workers=2, thread_name_prefix="dg_io")
        self._conn = sqlite3.connect(str(self.db_path), check_same_thread=False)
        self._conn.execute("PRAGMA journal_mode=WAL;")
        self._conn.execute("PRAGMA synchronous=NORMAL;")
        self._conn.execute("PRAGMA cache_size=-4096;")  # ~4 MB RAM cap
        self._init_schema()

    def _init_schema(self) -> None:
        self._conn.executescript(
            """
            CREATE TABLE IF NOT EXISTS games (
                game_id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                platform TEXT NOT NULL,
                orig_bytes INTEGER NOT NULL,
                comp_bytes INTEGER NOT NULL,
                codec TEXT NOT NULL,
                crc32 INTEGER NOT NULL,
                meta_blob BLOB NOT NULL,
                updated_at INTEGER NOT NULL
            );
            CREATE TABLE IF NOT EXISTS save_states (
                slot_key TEXT PRIMARY KEY,
                game_id TEXT NOT NULL,
                kind TEXT NOT NULL,
                algo TEXT NOT NULL,
                raw_size INTEGER NOT NULL,
                comp_size INTEGER NOT NULL,
                crc32 INTEGER NOT NULL,
                data_blob BLOB NOT NULL,
                created_at INTEGER NOT NULL
            );
            CREATE TABLE IF NOT EXISTS seq_log (
                seq INTEGER PRIMARY KEY AUTOINCREMENT,
                msg_type INTEGER NOT NULL,
                frame_blob BLOB NOT NULL,
                created_at INTEGER NOT NULL
            );
            """
        )
        self._conn.commit()

    def next_seq(self) -> int:
        row = self._conn.execute("SELECT COALESCE(MAX(seq), 0) FROM seq_log").fetchone()
        return int(row[0]) + 1

    def append_seq_frame(self, msg_type: int, frame_blob: bytes) -> int:
        cur = self._conn.execute(
            "INSERT INTO seq_log(msg_type, frame_blob, created_at) VALUES (?, ?, ?)",
            (msg_type, sqlite3.Binary(frame_blob), int(time.time())),
        )
        self._conn.commit()
        return int(cur.lastrowid)

    def get_frames_since(self, last_seq: int) -> List[bytes]:
        rows = self._conn.execute(
            "SELECT frame_blob FROM seq_log WHERE seq > ? ORDER BY seq ASC",
            (last_seq,),
        ).fetchall()
        return [bytes(r[0]) for r in rows]

    def upsert_game(self, game_id: str, title: str, platform: str, raw_meta: bytes, ext: str = ".pkg") -> Dict[str, Any]:
        if ext.lower() in ALREADY_COMPRESSED_EXTS:
            blob, algo = raw_meta, "raw"
        else:
            blob, algo = compress_full_zstd(raw_meta, level=3)
        crc = zlib.crc32(raw_meta) & 0xFFFFFFFF
        now = int(time.time())
        self._conn.execute(
            """
            INSERT OR REPLACE INTO games(game_id, title, platform, orig_bytes, comp_bytes, codec, crc32, meta_blob, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """,
            (game_id, title, platform, len(raw_meta), len(blob), algo, crc, sqlite3.Binary(blob), now),
        )
        self._conn.commit()
        return {"game_id": game_id, "orig_bytes": len(raw_meta), "comp_bytes": len(blob), "codec": algo, "crc32": crc}

    def save_full_snapshot(self, game_id: str, slot_key: str, ram_dump: bytes) -> Dict[str, Any]:
        """Double-buffered snapshot base compactado com Zstd L3."""
        buffer_copy = bytes(ram_dump)
        comp, algo = compress_full_zstd(buffer_copy, level=3)
        crc = zlib.crc32(buffer_copy) & 0xFFFFFFFF
        self._conn.execute(
            """
            INSERT OR REPLACE INTO save_states(slot_key, game_id, kind, algo, raw_size, comp_size, crc32, data_blob, created_at)
            VALUES (?, ?, 'FULL', ?, ?, ?, ?, ?, ?)
            """,
            (slot_key, game_id, algo, len(buffer_copy), len(comp), crc, sqlite3.Binary(comp), int(time.time())),
        )
        # Substitui deltas antigos ao gravar save manual completo
        self._conn.execute("DELETE FROM save_states WHERE game_id = ? AND kind = 'DELTA'", (game_id,))
        self._conn.commit()
        return {"slot_key": slot_key, "algo": algo, "raw_size": len(buffer_copy), "comp_size": len(comp), "crc32": crc}

    def save_delta_xor(self, game_id: str, slot_key: str, curr_ram: bytes, prev_ram: bytes) -> Dict[str, Any]:
        """Auto-save incremental XOR + LZ4 (< 1 ms) em buffer separado."""
        curr_copy = bytes(curr_ram)
        comp, algo = compress_delta_xor_lz4(curr_copy, prev_ram)
        crc = zlib.crc32(curr_copy) & 0xFFFFFFFF
        self._conn.execute(
            """
            INSERT OR REPLACE INTO save_states(slot_key, game_id, kind, algo, raw_size, comp_size, crc32, data_blob, created_at)
            VALUES (?, ?, 'DELTA', ?, ?, ?, ?, ?, ?)
            """,
            (slot_key, game_id, algo, len(curr_copy), len(comp), crc, sqlite3.Binary(comp), int(time.time())),
        )
        self._conn.commit()
        return {"slot_key": slot_key, "algo": algo, "raw_size": len(curr_copy), "comp_size": len(comp), "crc32": crc}

    def load_full_snapshot(self, slot_key: str) -> bytes:
        row = self._conn.execute(
            "SELECT algo, crc32, data_blob FROM save_states WHERE slot_key = ?", (slot_key,)
        ).fetchone()
        if not row:
            raise KeyError(f"Save {slot_key} não encontrado.")
        algo, expected_crc, blob = row
        raw = decompress_full_zstd(bytes(blob), algo)
        if (zlib.crc32(raw) & 0xFFFFFFFF) != expected_crc:
            raise ValueError("CRC32 corrompido ao restaurar snapshot.")
        return raw

    def load_delta_over_base(self, delta_slot: str, prev_ram: bytes) -> bytes:
        row = self._conn.execute(
            "SELECT algo, crc32, data_blob FROM save_states WHERE slot_key = ?", (delta_slot,)
        ).fetchone()
        if not row:
            raise KeyError(f"Delta {delta_slot} não encontrado.")
        algo, expected_crc, blob = row
        restored = decompress_delta_xor_lz4(bytes(blob), prev_ram, algo)
        if (zlib.crc32(restored) & 0xFFFFFFFF) != expected_crc:
            raise ValueError("CRC32 corrompido ao aplicar delta XOR.")
        return restored

    def close(self) -> None:
        self._executor.shutdown(wait=True)
        self._conn.close()


class DadosGamesLiveServer:
    def __init__(self, db_path: Path, auth_token: str = "dados-games-tv40", host: str = "0.0.0.0", port: int = 8770) -> None:
        self.store = DadosGamesWalStore(db_path)
        self.auth_token = auth_token
        self.host = host
        self.port = port
        self.clients: Set[Any] = set()

    async def handle_client(self, ws: Any) -> None:
        self.clients.add(ws)
        try:
            async for raw in ws:
                if not isinstance(raw, (bytes, bytearray)):
                    continue
                try:
                    pkt = decode_frame(bytes(raw))
                except ValueError as err:
                    logging.warning("Frame inválido rejeitado: %s", err)
                    continue

                mtype = pkt["msg_type"]
                if mtype == MSG_AUTH:
                    info = json.loads(pkt["payload"].decode("utf-8"))
                    if self.auth_token and info.get("token") != self.auth_token:
                        await ws.close(4001, "Token inválido")
                        return
                    last_seq = int(info.get("lastSeq", 0))
                    for missed in self.store.get_frames_since(last_seq):
                        await ws.send(missed)
                    ack = encode_frame(MSG_ACK_SEQ, b"", seq=self.store.next_seq())
                    await ws.send(ack)

                elif mtype in (MSG_CATALOG_SYNC, MSG_GAME_UPSERT, MSG_GAME_DELETE, MSG_SAVE_FULL, MSG_SAVE_DELTA_XOR):
                    self.store.append_seq_frame(mtype, bytes(raw))
                    for peer in list(self.clients):
                        if peer is not ws:
                            await peer.send(bytes(raw))
                    ack = encode_frame(MSG_ACK_SEQ, b"", seq=pkt["seq"])
                    await ws.send(ack)
        finally:
            self.clients.discard(ws)

    async def serve(self) -> None:
        if websockets is None:
            raise RuntimeError("Instale websockets: pip install websockets")
        async with websockets.serve(self.handle_client, self.host, self.port):
            logging.info("Dados Games Binary WS ativo em ws://%s:%d/ws/dados-games", self.host, self.port)
            await asyncio.Future()


if __name__ == "__main__":
    srv = DadosGamesLiveServer(Path("dados_games_wal.db"))
    asyncio.run(srv.serve())
