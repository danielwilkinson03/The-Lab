#!/usr/bin/env python3
"""Makes the app's exercise demos from a copy of https://github.com/cihataykas/talktofit-3d-exercises (MIT).

python3 -I exercise-demos/make_demos.py <folder with that repo> <version or commit of it>

Needs numpy. It takes only the exercises in demos.txt and the male body, and stores the numbers in fewer bytes: a pose
of a joint as a turn and a place instead of twelve decimals. docs/DEMOS.md says what that costs in precision.
`Packed.kt` in exercise-player/ turns the files back into what the player expects. Change both together.
"""
import json
import re
import shutil
import struct
import sys
import zlib
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
OUT = HERE.parent / "exercise-player/src/main/assets/demos"
RAW, POSES, NUMBERS, SHORTS, NORMALS, LIKE = range(6)
# A file name comes from the downloaded data, so it may not lead out of its folder.
NAME = re.compile(r"[A-Za-z0-9][A-Za-z0-9_-]*")


def name(text):
    if not isinstance(text, str) or not NAME.fullmatch(text):
        raise SystemExit(f"Not a name this script accepts: {text!r}")
    return text


def head(kind, stride):
    return struct.pack("<BH", kind, stride)


def shuffled(values, stride):
    """Steps from one row to the next, first all low bytes and then all high ones. Zip files get much smaller this way."""
    rows = values.astype(np.int64).reshape(-1, stride)
    steps = np.diff(rows, axis=0, prepend=np.zeros((1, stride), np.int64))
    # By column, so that what changes in the same way is side by side.
    flat = (steps.T.reshape(-1) & 0xFFFF).astype("<u2").tobytes()
    return flat[0::2] + flat[1::2]


def quaternions(turns):
    """Turns as x, y, z, w. The largest of the four is worked out first, which is always precise."""
    m = turns.reshape(-1, 3, 3).astype(np.float64)
    trace = np.trace(m, axis1=1, axis2=2)
    big = np.argmax(np.stack([m[:, 0, 0], m[:, 1, 1], m[:, 2, 2], trace], 1), 1)
    q = np.zeros((len(m), 4))
    for i in range(3):
        j, k, at = (i + 1) % 3, (i + 2) % 3, big == i
        s = m[at]
        q[at, i] = 1 + s[:, i, i] - s[:, j, j] - s[:, k, k]
        q[at, j] = s[:, j, i] + s[:, i, j]
        q[at, k] = s[:, k, i] + s[:, i, k]
        q[at, 3] = s[:, k, j] - s[:, j, k]
    at = big == 3
    s = m[at]
    q[at] = np.stack([s[:, 2, 1] - s[:, 1, 2], s[:, 0, 2] - s[:, 2, 0], s[:, 1, 0] - s[:, 0, 1], 1 + trace[at]], 1)
    return q / np.linalg.norm(q, axis=1, keepdims=True)


def numbers(data, stride):
    """Decimals as whole steps between the lowest and the highest of each column."""
    rows = np.frombuffer(data, "<f4").reshape(-1, stride)
    low = rows.min(0)
    step = np.maximum((rows.max(0) - low) / 65535, np.float32(1e-12)).astype("<f4")
    steps = np.clip(np.rint((rows.astype(np.float64) - low) / step), 0, 65535)
    return head(NUMBERS, stride) + low.astype("<f4").tobytes() + step.tobytes() + shuffled(steps, stride)


def poses(data, joints):
    m = np.frombuffer(data, "<f4").reshape(-1, joints, 3, 4)
    turns = m[..., :3]
    if np.abs(turns @ turns.swapaxes(2, 3) - np.eye(3)).max() > 1e-3 or np.linalg.det(turns).min() < 0:
        raise SystemExit("A joint is stretched, which this format cannot hold")
    q = quaternions(turns).reshape(-1, joints, 4)
    # The same turn can be written with all signs changed. Stay with those of the pose before.
    for i in range(1, len(q)):
        q[i] *= np.where((q[i] * q[i - 1]).sum(-1, keepdims=True) < 0, -1, 1)
    moves = np.ascontiguousarray(m[..., 3]).astype("<f4").tobytes()
    return head(POSES, joints) + shuffled(np.rint(q * 32767), 4 * joints) + numbers(moves, 3 * joints)[3:]


def shorts(data):
    return head(SHORTS, 1) + shuffled(np.frombuffer(data, "<u2"), 1)


def packed(header, payload, encode):
    """The header as it was, then every section in the order of the file."""
    text = json.dumps(header, separators=(",", ":"), ensure_ascii=False).encode()
    out = [b"LAB1", struct.pack("<I", len(text)), text]
    for key, (start, size) in sorted(header["layout"].items(), key=lambda item: item[1][0]):
        if start < 0 or size < 0 or start + size > len(payload):
            raise SystemExit(f"Damaged section {key}")
        part = encode(key, payload[start : start + size]) if size else None
        part = part or head(RAW, 0) + payload[start : start + size]
        out += [struct.pack("<I", len(part)), part]
    return b"".join(out)


def clip(path, joints_of):
    data = path.read_bytes()
    start = struct.unpack("<I", data[4:8])[0]
    if data[:4] != b"TTF1" or not 16 <= start < len(data):
        raise SystemExit(f"Not a clip: {path.name}")
    header = json.loads(data[8:start])
    if header.get("offsets"):
        raise SystemExit(f"{path.name} uses offsets, which this format does not hold yet")
    joints = joints_of(name(header["rig"]))
    paths = set(header["paths"].values())
    strides = {p + "Bar": 3 for p in paths}
    strides |= {p + "Parts": 6 * sum(len(part) == 4 for part in header.get("parts", [])) for p in paths}
    strides |= {p + "Rigid": 7 * len(header.get("rigid", [])) for p in paths}

    def encode(key, part):
        if key in paths:
            return poses(part, joints)
        if strides.get(key):
            return numbers(part, strides[key])
        if key == "faces":
            return shorts(part)
        return None

    return header, packed(header, data[start:], encode)


def equipment(folder, piece):
    header = json.loads((folder / f"{piece}.json").read_text())

    def encode(key, part):
        if key == "positions":
            return numbers(part, 3)
        if key == "normals":
            n = np.frombuffer(part, "<f4").reshape(-1, 3)
            n = np.rint(n / np.maximum(np.linalg.norm(n, axis=1, keepdims=True), 1e-9) * 127).astype(np.int8)
            return head(NORMALS, 3) + n.T.tobytes()
        return shorts(part) if key == "indices" else None

    return packed(header, (folder / f"{piece}.bin").read_bytes(), encode)


def main():
    if len(sys.argv) != 3:
        raise SystemExit(__doc__)
    repo, version = Path(sys.argv[1]), sys.argv[2]
    data = repo / "data"
    lines = [line for line in (HERE / "demos.txt").read_text().splitlines() if line and not line.startswith("#")]
    wanted = sorted({name(line.split("|")[1].strip()) for line in lines})
    rigs, pieces = {}, set()

    def joints_of(rig):
        if rig not in rigs:
            rigs[rig] = json.loads((data / f"rigs/{rig}.json").read_text())
        return len(rigs[rig]["joints"])

    shutil.rmtree(OUT, ignore_errors=True)
    for folder in ("clips", "rigs", "equipment", "skins"):
        (OUT / folder).mkdir(parents=True)
    for exercise in wanted:
        header, out = clip(data / f"clips/{exercise}-male.bin", joints_of)
        (OUT / f"clips/{exercise}.bin").write_bytes(out)
        used = [header.get("stationary"), header.get("prop"), *(p[0] for p in header.get("pieces", [])), *header.get("rigid", [])]
        pieces |= {name(piece) for piece in used if piece}
    # The bodies differ in their hands and little else, so all but the first say only what is different.
    base = min(rigs)
    first = (data / f"rigs/{base}.bin").read_bytes()
    for rig, header in rigs.items():
        payload = (data / f"rigs/{rig}.bin").read_bytes()

        def encode(key, part):
            alone = shorts(part) if key in ("weld", "indices") else None
            start, size = header["layout"][key]
            if rig == base or header["layout"][key] != rigs[base]["layout"].get(key):
                return alone
            like = head(LIKE, 0) + bytes(np.frombuffer(part, np.uint8) ^ np.frombuffer(first[start : start + size], np.uint8))
            return min(like, alone or head(RAW, 0) + part, key=lambda option: len(zlib.compress(option)))

        out = packed(header if rig == base else {**header, "like": base}, payload, encode)
        (OUT / f"rigs/{rig}.bin").write_bytes(out)
    for piece in sorted(pieces):
        (OUT / f"equipment/{piece}.bin").write_bytes(equipment(data / "equipment", piece))
    shutil.copyfile(data / "skins/male.jpg", OUT / "skins/male.jpg")

    catalog = {e["id"]: e for e in json.loads((data / "catalog.json").read_text())}
    keys = ("id", "muscles", "mistakes")
    rows = [json.dumps({k: catalog[i][k] for k in keys}, ensure_ascii=False, separators=(",", ":")) for i in wanted]
    (OUT / "catalog.json").write_text("[\n" + ",\n".join(rows) + "\n]\n")
    shutil.copyfile(HERE / "demos.txt", OUT / "demos.txt")
    (OUT / "version.txt").write_text(f"talktofit-3d-exercises {version}\n")
    print(f"{len(lines)} exercises, {len(wanted)} demos, {len(pieces)} pieces of equipment")


if __name__ == "__main__":
    main()
