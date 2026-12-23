import tempfile
from pathlib import Path
import dados_games_binary_server as dg


def test_dgm1_binary_frame_roundtrip():
    payload = b"\x01\x02\x03PS5_BINARY_STATE" * 16
    frame = dg.encode_frame(dg.MSG_SAVE_FULL, payload, seq=42, codec=dg.CODEC_ZSTD_FULL, flags=0x05)
    assert frame[:4] == b"DGM1"
    dec = dg.decode_frame(frame)
    assert dec["seq"] == 42
    assert dec["msg_type"] == dg.MSG_SAVE_FULL
    assert dec["payload"] == payload


def _run_wal_checks(base_dir: Path):
    store = dg.DadosGamesWalStore(base_dir / "dados_games.db")
    try:
        # 1. Game upsert + smart media skip
        r_pkg = store.upsert_game("gow5", "God of War", "PS5", b"A" * 8192, ext=".pkg")
        assert r_pkg["comp_bytes"] < r_pkg["orig_bytes"]
        r_ogg = store.upsert_game("bgm1", "OST Audio", "PS5", b"OggS" * 512, ext=".ogg")
        assert r_ogg["codec"] == "raw" and r_ogg["comp_bytes"] == r_ogg["orig_bytes"]

        # 2. Full snapshot (Zstd/zlib) + lossless restore
        ram_base = bytearray(b"\x00" * 16384)
        ram_base[100:120] = b"PLAYER_POS_X100_Y200"
        rep_full = store.save_full_snapshot("gow5", "slot_1_full", bytes(ram_base))
        assert rep_full["comp_size"] < rep_full["raw_size"]
        assert store.load_full_snapshot("slot_1_full") == bytes(ram_base)

        # 3. Incremental XOR + LZ4 delta (< few bytes) + lossless restore
        ram_next = bytearray(ram_base)
        ram_next[100:120] = b"PLAYER_POS_X105_Y204"
        rep_delta = store.save_delta_xor("gow5", "slot_1_delta_01", bytes(ram_next), bytes(ram_base))
        assert rep_delta["comp_size"] < 200
        restored = store.load_delta_over_base("slot_1_delta_01", bytes(ram_base))
        assert restored == bytes(ram_next)

        # 4. Sequence offset replay for offline reconnect
        f1 = dg.encode_frame(dg.MSG_GAME_UPSERT, b"game1", seq=1)
        f2 = dg.encode_frame(dg.MSG_GAME_UPSERT, b"game2", seq=2)
        s1 = store.append_seq_frame(dg.MSG_GAME_UPSERT, f1)
        s2 = store.append_seq_frame(dg.MSG_GAME_UPSERT, f2)
        assert s2 > s1
        missed = store.get_frames_since(s1)
        assert len(missed) == 1 and missed[0] == f2
    finally:
        store.close()


def test_wal_store_full_snapshot_and_xor_delta_and_seq_replay(tmp_path: Path | None = None):
    if tmp_path is None:
        with tempfile.TemporaryDirectory() as td:
            _run_wal_checks(Path(td))
    else:
        _run_wal_checks(Path(tmp_path))


if __name__ == "__main__":
    test_dgm1_binary_frame_roundtrip()
    test_wal_store_full_snapshot_and_xor_delta_and_seq_replay()
    print("ALL DADOS GAMES TESTS PASSED")
