#!/usr/bin/env python3
import argparse
import json
import struct
import zlib
from pathlib import Path


TABLE_OFFSET = 0x30
FOOTER_PREFIX = b"\nPROMPT_CRC="
ROW_SIZE = 12


def u32(data, offset):
    return struct.unpack_from("<I", data, offset)[0]


def p32(data, offset, value):
    struct.pack_into("<I", data, offset, value)


def parse_container(data):
    total_count = u32(data, 0x28)
    entries = []

    for index in range(total_count):
        row = TABLE_OFFSET + index * ROW_SIZE
        offset = u32(data, row)
        length = u32(data, row + 4)
        entries.append(
            {
                "index": index,
                "offset": offset,
                "length": length,
                "id": u32(data, row + 8),
                "file": None if length == 0 else f"{index:02d}_id_{signed32(u32(data, row + 8))}.aac",
            }
        )

    payload_entries = [entry for entry in entries if entry["length"] > 0]
    if not payload_entries:
        raise SystemExit("No payload entries found")

    footer_offset = max(entry["offset"] + entry["length"] for entry in payload_entries)
    footer = data[footer_offset:]
    if not footer.startswith(FOOTER_PREFIX):
        raise SystemExit("Unexpected footer; refusing to repack unknown layout")

    expected_crc = int(footer[len(FOOTER_PREFIX) : len(FOOTER_PREFIX) + 8], 16)
    actual_crc = zlib.crc32(data[:footer_offset]) & 0xFFFFFFFF
    if expected_crc != actual_crc:
        raise SystemExit(f"CRC mismatch: footer={expected_crc:08X}, actual={actual_crc:08X}")

    return {
        "magic": data[8:24].rstrip(b"\0").decode("ascii", "replace"),
        "header_length": min(entry["offset"] for entry in payload_entries),
        "entries": entries,
    }


def signed32(value):
    return value if value < 0x80000000 else value - 0x100000000


def unpack(args):
    source = Path(args.bin)
    out_dir = Path(args.out)
    data = source.read_bytes()
    meta = parse_container(data)

    out_dir.mkdir(parents=True, exist_ok=True)
    manifest_entries = []
    extracted = 0
    for entry in meta["entries"]:
        if entry["file"] is not None:
            payload = data[entry["offset"] : entry["offset"] + entry["length"]]
            (out_dir / entry["file"]).write_bytes(payload)
            extracted += 1
        manifest_entries.append({"file": entry["file"], "id": entry["id"]})

    manifest = {
        "source": str(source),
        "magic": meta["magic"],
        "header_hex": data[: meta["header_length"]].hex(),
        "entries": manifest_entries,
    }
    (out_dir / "manifest.json").write_text(json.dumps(manifest, indent=2), encoding="utf-8")
    print(f"Extracted {extracted} AAC files to {out_dir}")


def pack(args):
    in_dir = Path(args.dir)
    out_bin = Path(args.out)
    manifest = json.loads((in_dir / "manifest.json").read_text(encoding="utf-8"))
    header = bytearray.fromhex(manifest["header_hex"])

    payloads = []
    offset = len(header)
    for index, entry in enumerate(manifest["entries"]):
        row = TABLE_OFFSET + index * ROW_SIZE
        p32(header, row, offset)
        p32(header, row + 8, int(entry["id"]) & 0xFFFFFFFF)

        if entry["file"] is None:
            p32(header, row + 4, 0)
            continue

        payload = (in_dir / entry["file"]).read_bytes()
        payloads.append(payload)
        p32(header, row + 4, len(payload))
        offset += len(payload)

    body = bytes(header) + b"".join(payloads)
    crc = zlib.crc32(body) & 0xFFFFFFFF
    out_bin.write_bytes(body + FOOTER_PREFIX + f"{crc:08X}".encode("ascii"))
    print(f"Wrote {out_bin} with PROMPT_CRC={crc:08X}")


def main():
    parser = argparse.ArgumentParser(description="Unpack/repack OnePlus Buds 3 melody-model-dress .bin")
    sub = parser.add_subparsers(required=True)

    p_unpack = sub.add_parser("unpack")
    p_unpack.add_argument("bin")
    p_unpack.add_argument("out")
    p_unpack.set_defaults(func=unpack)

    p_pack = sub.add_parser("pack")
    p_pack.add_argument("dir")
    p_pack.add_argument("out")
    p_pack.set_defaults(func=pack)

    args = parser.parse_args()
    args.func(args)


if __name__ == "__main__":
    main()
