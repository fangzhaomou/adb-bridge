#!/usr/bin/env python3
"""
ABDIFF1: Zero-dependency binary patch generator & verifier for Android APK incremental OTA.

Format (all multi-byte integers big-endian; varints unsigned LEB128):
  Header (60 bytes, uncompressed):
    [0..8)    magic          = b"ABDIFF1\x00"
    [8..16)   targetSize     = uint64
    [16..20)  opCount        = uint32
    [20..24)  opsZipLen      = uint32
    [24..28)  diffZipLen     = uint32
    [28..60)  targetSha256   = 32 raw bytes
  Payload (3 independent zlib streams for optimal compression ratio):
    1) opsZip     (opsZipLen bytes)  -> sequence of `opCount` records:
         type=0 (COPY):     varint(oldOffset), varint(length)
         type=1 (LITERAL):  varint(length)                 [consumes `length` bytes from litStream]
         type=2 (ADD_DIFF): varint(oldOffset), varint(length) [consumes `length` bytes from diffStream]
    2) diffZip    (diffZipLen bytes) -> raw byte deltas `(new[i] - old[i]) & 0xFF`
    3) litZip     (remaining bytes)  -> raw literal bytes

100% byte-for-byte exact reconstruction (preserves APK Signature Scheme v1/v2/v3).
Decodable on Android using only JDK standard `java.util.zip.InflaterInputStream`.
"""

import hashlib
import struct
import sys
import time
import zlib

MAGIC = b"ABDIFF1\x00"
HEADER_FMT = ">8sQIII32s"
HEADER_SIZE = struct.calcsize(HEADER_FMT)  # 60 bytes

OP_COPY = 0
OP_LITERAL = 1
OP_ADD_DIFF = 2


def put_varint(buf: bytearray, val: int) -> None:
    if val < 0:
        raise ValueError(f"Negative varint: {val}")
    while val >= 0x80:
        buf.append((val & 0x7F) | 0x80)
        val >>= 7
    buf.append(val)


def read_varint(data: bytes, pos: int) -> tuple[int, int]:
    val = 0
    shift = 0
    while True:
        b = data[pos]
        pos += 1
        val |= (b & 0x7F) << shift
        if (b & 0x80) == 0:
            return val, pos
        shift += 7


def _emit_region(
    old_b: bytes,
    new_b: bytes,
    new_start: int,
    new_end: int,
    hint_old_offset: int | None,
    ops: bytearray,
    diffs: bytearray,
    lits: bytearray,
) -> int:
    """Emit either ADD_DIFF (when bytes closely match shifted old region) or LITERAL."""
    length = new_end - new_start
    if length <= 0:
        return 0

    # Check if aligning against hint_old_offset produces high zero-delta ratio
    if hint_old_offset is not None and hint_old_offset >= 0 and hint_old_offset + length <= len(old_b) and length >= 16:
        sample_step = max(1, length // 128)
        zeros = 0
        samples = 0
        for off in range(0, length, sample_step):
            samples += 1
            if new_b[new_start + off] == old_b[hint_old_offset + off]:
                zeros += 1
        if zeros * 100 >= samples * 28:
            ops.append(OP_ADD_DIFF)
            put_varint(ops, hint_old_offset)
            put_varint(ops, length)
            o_slice = old_b[hint_old_offset : hint_old_offset + length]
            n_slice = new_b[new_start:new_end]
            diffs.extend((nb - ob) & 0xFF for nb, ob in zip(n_slice, o_slice))
            return 1

    ops.append(OP_LITERAL)
    put_varint(ops, length)
    lits.extend(new_b[new_start:new_end])
    return 1


def generate_patch(old_b: bytes, new_b: bytes) -> bytes:
    """Generate ABDIFF1 binary patch from old_b -> new_b."""
    old_len = len(old_b)
    new_len = len(new_b)

    # Index 20-byte anchors every 4 bytes (fast in pure Python, high recall on DEX + ZIP)
    anchor_len = 20
    step = 4
    index: dict[bytes, int] = {}
    for pos in range(0, old_len - anchor_len + 1, step):
        key = old_b[pos : pos + anchor_len]
        if key not in index:
            index[key] = pos

    ops = bytearray()
    diffs = bytearray()
    lits = bytearray()
    op_count = 0

    i = 0
    lit_start = 0
    last_delta: int | None = None  # old_pos - new_pos of previous match

    while i + anchor_len <= new_len:
        key = new_b[i : i + anchor_len]
        old_pos = index.get(key)
        if old_pos is None:
            i += 1
            continue

        # Extend backward into pending gap
        back = 0
        while i - back > lit_start and old_pos - back > 0 and new_b[i - back - 1] == old_b[old_pos - back - 1]:
            back += 1
        match_new_start = i - back
        match_old_start = old_pos - back

        # Extend forward as far as bytes match
        fwd = anchor_len
        max_fwd = min(new_len - i, old_len - old_pos)
        # Fast chunk skip (64-byte stride) for multi-MB identical regions like libadb.so
        while fwd + 64 <= max_fwd and new_b[i + fwd : i + fwd + 64] == old_b[old_pos + fwd : old_pos + fwd + 64]:
            fwd += 64
        while fwd < max_fwd and new_b[i + fwd] == old_b[old_pos + fwd]:
            fwd += 1

        match_len = back + fwd

        # Try bridging small gap from lit_start..match_new_start using ADD_DIFF
        if match_new_start > lit_start:
            gap_len = match_new_start - lit_start
            # Prefer alignment from upcoming match, fallback to previous match
            hint_old = match_old_start - gap_len
            if hint_old < 0 or hint_old + gap_len > old_len:
                hint_old = (lit_start + last_delta) if last_delta is not None else None
            op_count += _emit_region(old_b, new_b, lit_start, match_new_start, hint_old, ops, diffs, lits)

        # Emit COPY op
        ops.append(OP_COPY)
        put_varint(ops, match_old_start)
        put_varint(ops, match_len)
        op_count += 1

        last_delta = match_old_start - match_new_start
        i = match_new_start + match_len
        lit_start = i

    if lit_start < new_len:
        hint_old = (lit_start + last_delta) if last_delta is not None else None
        op_count += _emit_region(old_b, new_b, lit_start, new_len, hint_old, ops, diffs, lits)

    ops_zip = zlib.compress(bytes(ops), level=9)
    diff_zip = zlib.compress(bytes(diffs), level=9)
    lit_zip = zlib.compress(bytes(lits), level=9)
    target_sha = hashlib.sha256(new_b).digest()

    header = struct.pack(
        HEADER_FMT,
        MAGIC,
        new_len,
        op_count,
        len(ops_zip),
        len(diff_zip),
        target_sha,
    )
    return header + ops_zip + diff_zip + lit_zip


def apply_patch(old_b: bytes, patch_b: bytes) -> bytes:
    """Apply ABDIFF1 patch to old_b and verify SHA-256 matches header."""
    if len(patch_b) < HEADER_SIZE:
        raise ValueError("Patch too short")
    magic, target_size, op_count, ops_zlen, diff_zlen, target_sha = struct.unpack(
        HEADER_FMT, patch_b[:HEADER_SIZE]
    )
    if magic != MAGIC:
        raise ValueError(f"Invalid patch magic: {magic!r}")

    p1 = HEADER_SIZE + ops_zlen
    p2 = p1 + diff_zlen
    if p2 > len(patch_b):
        raise ValueError("Truncated patch payload")

    ops = zlib.decompress(patch_b[HEADER_SIZE:p1])
    diffs = zlib.decompress(patch_b[p1:p2])
    lits = zlib.decompress(patch_b[p2:])

    out = bytearray()
    op_pos = 0
    diff_pos = 0
    lit_pos = 0

    for _ in range(op_count):
        op = ops[op_pos]
        op_pos += 1
        if op == OP_COPY:
            old_off, op_pos = read_varint(ops, op_pos)
            length, op_pos = read_varint(ops, op_pos)
            out.extend(old_b[old_off : old_off + length])
        elif op == OP_LITERAL:
            length, op_pos = read_varint(ops, op_pos)
            out.extend(lits[lit_pos : lit_pos + length])
            lit_pos += length
        elif op == OP_ADD_DIFF:
            old_off, op_pos = read_varint(ops, op_pos)
            length, op_pos = read_varint(ops, op_pos)
            o_slice = old_b[old_off : old_off + length]
            d_slice = diffs[diff_pos : diff_pos + length]
            out.extend((ob + db) & 0xFF for ob, db in zip(o_slice, d_slice))
            diff_pos += length
        else:
            raise ValueError(f"Unknown opcode: {op}")

    result = bytes(out)
    if len(result) != target_size:
        raise ValueError(f"Reconstructed size {len(result)} != expected {target_size}")
    actual_sha = hashlib.sha256(result).digest()
    if actual_sha != target_sha:
        raise ValueError("Reconstructed SHA-256 mismatch")
    return result


def main() -> int:
    if len(sys.argv) < 2:
        print("Usage: abdiff.py diff <old> <new> <out.abdiff> | verify <old> <patch> <expected_new>", file=sys.stderr)
        return 1

    cmd = sys.argv[1]
    if cmd == "diff" and len(sys.argv) == 5:
        t0 = time.time()
        old_b = open(sys.argv[2], "rb").read()
        new_b = open(sys.argv[3], "rb").read()
        patch_b = generate_patch(old_b, new_b)
        with open(sys.argv[4], "wb") as f:
            f.write(patch_b)
        # Always self-verify reconstructed bytes before returning success!
        rebuilt = apply_patch(old_b, patch_b)
        assert rebuilt == new_b, "Self-verification failed!"
        elapsed = time.time() - t0
        ratio = len(patch_b) * 100.0 / len(new_b)
        print(
            f"ABDIFF1 ok in {elapsed:.2f}s: {len(old_b)} -> {len(new_b)} bytes, "
            f"patch={len(patch_b)} bytes ({ratio:.1f}% of full, saved {100.0 - ratio:.1f}%)"
        )
        return 0

    if cmd == "verify" and len(sys.argv) == 5:
        old_b = open(sys.argv[2], "rb").read()
        patch_b = open(sys.argv[3], "rb").read()
        expected_b = open(sys.argv[4], "rb").read()
        rebuilt = apply_patch(old_b, patch_b)
        if rebuilt != expected_b:
            print("FAIL: reconstructed bytes differ!", file=sys.stderr)
            return 2
        print(f"VERIFY OK: {len(rebuilt)} bytes exact SHA-256={hashlib.sha256(rebuilt).hexdigest()}")
        return 0

    print("Invalid arguments", file=sys.stderr)
    return 1


if __name__ == "__main__":
    raise SystemExit(main())
