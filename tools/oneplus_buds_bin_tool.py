#!/usr/bin/env python3
"""Проверка, распаковка и сборка Melody tone .bin (таблица 0x30, PROMPT_CRC)."""

import argparse
import json
import os
import re
import struct
import tempfile
import zlib
from pathlib import Path

TABLE_OFFSET = 0x30
FOOTER_PREFIX = b"\nPROMPT_CRC="
ROW_SIZE = 12
MAX_SIZE = 8 * 1024 * 1024


def u32(data, offset):
    return struct.unpack_from("<I", data, offset)[0]


def p32(data, offset, value):
    struct.pack_into("<I", data, offset, value)


def read_limited(path, limit=MAX_SIZE):
    with Path(path).open("rb") as stream:
        data = stream.read(limit + 1)
    if len(data) > limit:
        raise ValueError(f"Файл больше {limit} bytes")
    return data


def parse_container(data):
    if not 0x30 + 12 + len(FOOTER_PREFIX) + 8 <= len(data) <= MAX_SIZE:
        raise ValueError("Некорректный размер tone-контейнера")
    name = data[8:24].rstrip(b"\0")
    if not name or any(c < 32 or c > 126 for c in name):
        raise ValueError("Неизвестный header tone-контейнера")
    count = u32(data, 0x28)
    table_end = TABLE_OFFSET + count * ROW_SIZE
    if not 1 <= count <= 1024 or table_end > len(data):
        raise ValueError("Повреждена таблица звуков")
    entries = []
    for index in range(count):
        offset, length, slot_id = struct.unpack_from("<III", data, TABLE_OFFSET + index * ROW_SIZE)
        if offset < table_end or offset > len(data) or length > len(data) - offset:
            raise ValueError(f"Слот {index} выходит за пределы файла")
        entries.append(dict(index=index, offset=offset, length=length, id=slot_id,
                            file=None if not length else f"{index:02d}_id_{signed32(slot_id)}.aac"))
    payloads = sorted((entry for entry in entries if entry["length"]), key=lambda e: e["offset"])
    if not payloads:
        raise ValueError("Нет звуковых слотов")
    end = payloads[0]["offset"]
    for entry in payloads:
        if entry["offset"] < end:
            raise ValueError("Звуковые слоты пересекаются")
        end = entry["offset"] + entry["length"]
    footer = data[end:]
    if not re.fullmatch(re.escape(FOOTER_PREFIX) + rb"[0-9A-Fa-f]{8}", footer):
        raise ValueError("Некорректный PROMPT_CRC footer")
    actual = zlib.crc32(data[:end]) & 0xFFFFFFFF
    if int(footer[len(FOOTER_PREFIX):], 16) != actual:
        raise ValueError("PROMPT_CRC не совпадает")
    return dict(magic=name.decode("ascii"), theme_id=u32(data, 0),
                header_length=payloads[0]["offset"], entries=entries)


def validate_adts(data):
    pos = 0
    if not data:
        raise ValueError("Пустой AAC в непустом слоте")
    while pos < len(data):
        if len(data) - pos < 7 or data[pos] != 0xFF or data[pos + 1] & 0xF6 != 0xF0:
            raise ValueError("Повреждён AAC ADTS stream")
        a, b, c, d = data[pos + 2:pos + 6]
        if a >> 6 != 1 or (a >> 2) & 15 != 8 or ((a & 1) << 2) | (b >> 6) != 1:
            raise ValueError("Нужен AAC LC, 16000 Hz, mono")
        size = ((b & 3) << 11) | (c << 3) | (d >> 5)
        header = 7 if data[pos + 1] & 1 else 9
        if size < header or pos + size > len(data):
            raise ValueError("Неполный ADTS frame")
        pos += size


def validate_audio(data, meta):
    for slot in meta["entries"]:
        if slot["length"]:
            validate_adts(data[slot["offset"]:slot["offset"] + slot["length"]])


def signed32(value):
    return value if value < 0x80000000 else value - 0x100000000


def atomic_write(path, data):
    path = Path(path)
    fd, temporary = tempfile.mkstemp(prefix=f".{path.name}.", dir=path.parent)
    try:
        with os.fdopen(fd, "wb") as stream:
            stream.write(data)
        os.replace(temporary, path)
    finally:
        if os.path.exists(temporary):
            os.unlink(temporary)


def unpack(args):
    source, out_dir = Path(args.bin), Path(args.out)
    data = read_limited(source)
    meta = parse_container(data)
    end = meta["header_length"]
    for entry in meta["entries"]:
        if entry["offset"] != end:
            raise ValueError("Раскладка с padding/reordering не поддерживается для repack")
        end += entry["length"]
    out_dir.mkdir(parents=True, exist_ok=True)
    manifest_entries = []
    for entry in meta["entries"]:
        if entry["file"]:
            atomic_write(out_dir / entry["file"], data[entry["offset"]:entry["offset"] + entry["length"]])
        manifest_entries.append(dict(file=entry["file"], id=entry["id"]))
    manifest = dict(source=str(source), magic=meta["magic"], header_hex=data[:meta["header_length"]].hex(), entries=manifest_entries)
    atomic_write(out_dir / "manifest.json", json.dumps(manifest, indent=2).encode("utf-8"))
    print(f"Распаковано: {out_dir}, id={meta['theme_id']}, слотов={len(manifest_entries)}")


def pack(args):
    directory = Path(args.dir).resolve()
    manifest = json.loads(read_limited(directory / "manifest.json", 1024 * 1024))
    header = bytearray.fromhex(manifest["header_hex"])
    entries = manifest["entries"]
    if len(header) < TABLE_OFFSET or not isinstance(entries, list) or not 1 <= len(entries) <= 1024:
        raise ValueError("Некорректный manifest")
    if u32(header, 0x28) != len(entries) or len(header) < TABLE_OFFSET + len(entries) * ROW_SIZE:
        raise ValueError("Нельзя менять число слотов в manifest")
    if header[8:24].rstrip(b"\0").decode("ascii") != manifest["magic"]:
        raise ValueError("Имя темы не совпадает с header_hex")
    payloads = []
    offset = len(header)
    for index, entry in enumerate(entries):
        row = TABLE_OFFSET + index * ROW_SIZE
        slot_id = entry["id"]
        if type(slot_id) is not int or not 0 <= slot_id <= 0xFFFFFFFF or slot_id != u32(header, row + 8):
            raise ValueError("Нельзя менять id слота")
        original_size = u32(header, row + 4)
        name = entry["file"]
        if (name is None) != (original_size == 0):
            raise ValueError("Нельзя добавлять или удалять пустые слоты")
        p32(header, row, offset)
        if name is None:
            continue
        if not isinstance(name, str) or Path(name).name != name or (directory / name).is_symlink():
            raise ValueError("AAC должен быть обычным файлом внутри каталога набора")
        path = (directory / name).resolve()
        if path.parent != directory:
            raise ValueError("AAC выходит за пределы каталога")
        payload = read_limited(path)
        validate_adts(payload)
        if len(payload) > original_size and not getattr(args, "allow_larger", False):
            raise ValueError(f"{name}: {len(payload)} > исходных {original_size} bytes. Уменьшите bitrate")
        if offset + len(payload) + len(FOOTER_PREFIX) + 8 > MAX_SIZE:
            raise ValueError("Набор больше 8 MiB")
        p32(header, row + 4, len(payload))
        payloads.append(payload)
        offset += len(payload)
    body = bytes(header) + b"".join(payloads)
    crc = zlib.crc32(body) & 0xFFFFFFFF
    result = body + FOOTER_PREFIX + f"{crc:08X}".encode("ascii")
    parse_container(result)
    atomic_write(args.out, result)
    print(f"Собран {args.out}, PROMPT_CRC={crc:08X}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(required=True)
    extract = sub.add_parser("unpack")
    extract.add_argument("bin")
    extract.add_argument("out")
    extract.set_defaults(func=unpack)
    build = sub.add_parser("pack")
    build.add_argument("dir")
    build.add_argument("out")
    build.add_argument("--allow-larger", action="store_true", help="Явно разрешить превышение исходных слотов")
    build.set_defaults(func=pack)
    check = sub.add_parser("verify")
    check.add_argument("bin")
    check.set_defaults(func=lambda args: print(json.dumps(parse_container(read_limited(args.bin)), indent=2)))
    args = parser.parse_args()
    try:
        args.func(args)
    except (ValueError, KeyError, TypeError, OSError, struct.error) as exc:
        parser.exit(2, f"Ошибка: {exc}\n")


if __name__ == "__main__":
    main()
