#!/usr/bin/env python3
"""Экспериментальный OPlus tone RFCOMM uploader. Без --send только dry run."""

import argparse
import math
import re
import secrets
import socket
import struct
import time
import uuid as uuid_module
import zlib
from pathlib import Path
import oplus_tone_protocol_builder as builder
from oneplus_buds_bin_tool import parse_container, read_limited, validate_audio

DEFAULT_UUID = "0000079a-d102-11e1-9b23-00025b00a5a5"
CMD_SET_TONE = 1047


def build_apply_packet(tone, seq, tone_id, name):
    if not 0 <= tone_id <= 0xFFFFFFFF or not name or len(name.encode()) > 128 or "\0" in name:
        raise ValueError("Некорректный id или name для apply")
    return builder.Packet(CMD_SET_TONE, seq & 255,
                          struct.pack("<III", tone_id, len(tone), zlib.crc32(tone) & 0xFFFFFFFF) + name.encode())


def wait_for_cfm(sock, command, sequence, decoder, timeout=15.0):
    deadline = time.monotonic() + timeout
    old_timeout = sock.gettimeout()
    try:
        while time.monotonic() < deadline:
            sock.settimeout(max(0.001, deadline - time.monotonic()))
            try:
                data = sock.recv(4096)
            except socket.timeout:
                break
            if not data:
                raise ConnectionError("Наушники закрыли RFCOMM stream")
            for response in decoder.feed(data):
                if response.cmd == command | 0x8000 and response.seq == sequence:
                    if not response.payload:
                        raise ValueError("Пустое CFM без status")
                    if response.payload[0] != 0:
                        raise RuntimeError(f"cmd=0x{command:x}, status=0x{response.payload[0]:02x}")
                    return response
        raise TimeoutError(f"Нет ответа 0x{command | 0x8000:x} seq={sequence}")
    finally:
        sock.settimeout(old_timeout)


def send_packet(sock, packet, frame_size, delay, label, decoder=None):
    decoder = decoder if decoder is not None else builder.StreamDecoder()
    frames = builder.wrap_opov1(packet, frame_size)
    print(f"{label} cmd=0x{packet.cmd:x} seq={packet.seq} frames={len(frames)}")
    for frame in frames:
        sock.sendall(frame)
        if delay:
            time.sleep(delay)
    response = wait_for_cfm(sock, packet.cmd, packet.seq, decoder)
    print(f"  cfm cmd=0x{response.cmd:x} seq={response.seq} len={len(response.payload)} head={response.payload[:12].hex()}")


def drain_initial(sock):
    old_timeout = sock.gettimeout()
    deadline = time.monotonic() + 0.5
    size = 0
    try:
        while time.monotonic() < deadline and size < 65536:
            sock.settimeout(max(0.001, deadline - time.monotonic()))
            try:
                data = sock.recv(min(4096, 65536 - size))
            except socket.timeout:
                break
            if not data:
                raise ConnectionError("RFCOMM stream закрыт до начала передачи")
            size += len(data)
    finally:
        sock.settimeout(old_timeout)


def open_rfcomm_socket(address, uuid, channel=0):
    if not 0 <= channel <= 30:
        raise ValueError("Channel: 0 (SDP) или 1..30")
    bluetooth = None
    if channel == 0:
        try:
            import bluetooth
        except ImportError as exc:
            raise RuntimeError("Для SDP нужен PyBluez. Или задайте известный --channel явно") from exc
        services = bluetooth.find_service(uuid=uuid, address=address)
        ports = [service.get("port") for service in services if service.get("protocol") == "RFCOMM"]
        ports = [port for port in ports if isinstance(port, int) and 1 <= port <= 30]
        if not ports:
            raise ConnectionError("SDP: tone-сервис с указанным UUID не найден")
        channel = ports[0]
    if hasattr(socket, "AF_BLUETOOTH") and hasattr(socket, "BTPROTO_RFCOMM"):
        sock = socket.socket(socket.AF_BLUETOOTH, socket.SOCK_STREAM, socket.BTPROTO_RFCOMM)
    else:
        if bluetooth is None:
            try:
                import bluetooth
            except ImportError as exc:
                raise RuntimeError("Нужны native RFCOMM sockets или PyBluez") from exc
        sock = bluetooth.BluetoothSocket(bluetooth.RFCOMM)
    try:
        sock.settimeout(15.0)
        print(f"connect uuid={uuid} channel={channel}")
        sock.connect((address, channel))
        return sock
    except BaseException:
        sock.close()
        raise


def send_packets(address, uuid, packets, frame_size, delay, channel, apply_packet):
    sock = open_rfcomm_socket(address, uuid, channel)
    decoder = builder.StreamDecoder()
    try:
        drain_initial(sock)
        for index, packet in enumerate(packets, 1):
            send_packet(sock, packet, frame_size, delay, f"{index}/{len(packets)}", decoder)
        if apply_packet is not None:
            send_packet(sock, apply_packet, frame_size, delay, "apply", decoder)
    finally:
        sock.close()


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("bin", type=Path)
    parser.add_argument("--address", required=True, help="MAC спаренных наушников")
    parser.add_argument("--uuid", default=DEFAULT_UUID)
    parser.add_argument("--channel", type=int, default=0, help="0: SDP; 1..30: ручной override")
    parser.add_argument("--send", action="store_true")
    parser.add_argument("--apply", action="store_true")
    parser.add_argument("--tone-id", type=int, help="По умолчанию из header .bin")
    parser.add_argument("--tone-name", default="1")
    parser.add_argument("--delay", type=float, default=0.03)
    parser.add_argument("--device-type", type=int, default=4)
    parser.add_argument("--sync-token-hex", type=builder.parse_hex4, help="Без параметра генерируются свежие 4 bytes")
    parser.add_argument("--seq-start", type=lambda value: int(value, 0), default=0x4D)
    parser.add_argument("--chunk-size", type=int, default=builder.DEFAULT_CHUNK_SIZE)
    parser.add_argument("--block-size", type=int, default=builder.DEFAULT_BLOCK_SIZE)
    parser.add_argument("--frame-size", type=int, default=builder.DEFAULT_FRAME_SIZE)
    args = parser.parse_args(argv)
    try:
        if not re.fullmatch(r"(?:[0-9a-fA-F]{2}:){5}[0-9a-fA-F]{2}", args.address):
            raise ValueError("Некорректный Bluetooth MAC")
        if str(uuid_module.UUID(args.uuid)) != args.uuid.lower():
            raise ValueError("Нужен полный UUID")
        if not 0 <= args.channel <= 30 or not math.isfinite(args.delay) or not 0 <= args.delay <= 1:
            raise ValueError("Channel: 0..30; delay: 0..1 s")
        tone = read_limited(args.bin)
        meta = parse_container(tone)
        validate_audio(tone, meta)
        packets = builder.build_packets(tone, device_type=args.device_type, sync_token=args.sync_token_hex or secrets.token_bytes(4),
                                        seq_start=args.seq_start, chunk_size=args.chunk_size, block_size=args.block_size)
        count = sum(len(builder.wrap_opov1(packet, args.frame_size)) for packet in packets)
        tone_id = meta["theme_id"] if args.tone_id is None else args.tone_id
        apply_packet = build_apply_packet(tone, (args.seq_start + len(packets)) & 255, tone_id, args.tone_name) if args.apply else None
        print(f"size={len(tone)} packets={len(packets)} frames={count} id={tone_id} apply={bool(apply_packet)}")
        if not args.send:
            print("Dry run. Bluetooth не использован. Для записи добавьте --send")
            return 0
        send_packets(args.address, args.uuid, packets, args.frame_size, args.delay, args.channel, apply_packet)
        return 0
    except (ValueError, OSError, RuntimeError) as exc:
        parser.exit(2, f"Ошибка: {exc}\n")


if __name__ == "__main__":
    raise SystemExit(main())
