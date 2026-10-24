import argparse
import contextlib
import io
import json
from pathlib import Path
import struct
import sys
import tempfile
import types
import unittest
from unittest.mock import Mock, patch
import zlib

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "tools"))
import oneplus_buds_bin_tool as container
import oplus_tone_protocol_builder as protocol
import oplus_tone_rfcomm_uploader as uploader


def fix_crc(data):
    data = bytearray(data)
    data[-8:] = f"{zlib.crc32(data[:-20]) & 0xFFFFFFFF:08X}".encode()
    return bytes(data)


class Containers(unittest.TestCase):
    def setUp(self):
        self.source = ROOT / "examples/oneplus-buds4-fnaf.bin"
        self.data = self.source.read_bytes()

    def test_golden_roundtrip(self):
        for source in (ROOT / "examples").glob("*.bin"):
            with self.subTest(source=source), tempfile.TemporaryDirectory() as work, contextlib.redirect_stdout(io.StringIO()):
                directory = Path(work) / "unpacked"
                target = Path(work) / "out.bin"
                container.unpack(argparse.Namespace(bin=source, out=directory))
                container.pack(argparse.Namespace(dir=directory, out=target))
                self.assertEqual(target.read_bytes(), source.read_bytes())

    def test_invalid_header_and_footer(self):
        for data in (b"", self.data[:40], self.data[:-1], self.data + b"extra", self.data[:100] + b"x" + self.data[101:]):
            with self.subTest(size=len(data)), self.assertRaises(ValueError):
                container.parse_container(data)

    def test_bounds_and_overlap_with_valid_crc(self):
        for offset, value in ((0x28, 0xFFFFFFFF), (0x30, 0), (0x34, 0xFFFFFFFF), (0x3C, 156)):
            data = bytearray(self.data)
            struct.pack_into("<I", data, offset, value)
            with self.subTest(offset=offset), self.assertRaises(ValueError):
                container.parse_container(fix_crc(data))

    def test_variant_name_is_not_model_magic(self):
        data = bytearray(self.data)
        data[8:24] = b"BUYUNQIN".ljust(16, b"\0")
        self.assertEqual(container.parse_container(fix_crc(data))["magic"], "BUYUNQIN")

    def test_all_example_adts(self):
        for source in (ROOT / "examples").glob("*.bin"):
            data = source.read_bytes()
            for slot in container.parse_container(data)["entries"]:
                if slot["length"]:
                    container.validate_adts(data[slot["offset"]:slot["offset"] + slot["length"]])

    def test_manifest_validation(self):
        for mutation in ("count", "id", "escape", "symlink", "empty", "larger"):
            with self.subTest(mutation=mutation), tempfile.TemporaryDirectory() as work, contextlib.redirect_stdout(io.StringIO()):
                directory = Path(work) / "in"
                output = Path(work) / "out.bin"
                container.unpack(argparse.Namespace(bin=self.source, out=directory))
                manifest = json.loads((directory / "manifest.json").read_text())
                name = manifest["entries"][0]["file"]
                if mutation == "count": manifest["entries"].pop()
                if mutation == "id": manifest["entries"][0]["id"] = 2**40
                if mutation == "escape": manifest["entries"][0]["file"] = "../secret"
                if mutation == "empty": (directory / name).write_bytes(b"")
                if mutation == "larger": (directory / name).write_bytes((directory / name).read_bytes() * 2)
                if mutation == "symlink":
                    original = directory / name
                    outside = Path(work) / "outside.aac"
                    original.rename(outside)
                    original.symlink_to(outside)
                (directory / "manifest.json").write_text(json.dumps(manifest))
                with self.assertRaises(ValueError):
                    container.pack(argparse.Namespace(dir=directory, out=output))
                self.assertFalse(output.exists())

    def test_padding_refused_for_repack(self):
        data = bytearray(self.data)
        # Shift all payloads together, preserving an unknown gap after header.
        for index in range(9):
            pos = 48 + index * 12
            struct.pack_into("<I", data, pos, container.u32(data, pos) + 4)
        data = data[:156] + b"abcd" + data[156:]
        data = fix_crc(data)
        self.assertEqual(container.parse_container(data)["header_length"], 160)


class Protocol(unittest.TestCase):
    def test_every_split(self):
        frame = protocol.wrap_opov1(protocol.Packet(0x8300, 7, b"\0"))[0]
        for split in range(1, len(frame)):
            decoder = protocol.StreamDecoder()
            self.assertEqual(decoder.feed(frame[:split]), [])
            self.assertEqual(decoder.feed(frame[split:]), [protocol.Packet(0x8300, 7, b"\0")])

    def test_fragmented_bytewise(self):
        for size in (0, 1, 119, 120, 124, 125, 126, 650, 651, 4560, 65520):
            packet = protocol.Packet(0x8302, 255, bytes(i % 256 for i in range(size)))
            decoder = protocol.StreamDecoder()
            result = []
            for frame in protocol.wrap_opov1(packet):
                self.assertLessEqual(len(frame), 660)
                for byte in frame:
                    result.extend(decoder.feed(bytes([byte])))
            self.assertEqual(result, [packet])

    def test_malformed(self):
        for data in (b"\xaa\0", b"\xaa\x80\x80\x80", b"\xaa\x07\0\0\0\x83\x07\x01\0"):
            with self.subTest(data=data), self.assertRaises(ValueError):
                protocol.StreamDecoder().feed(data)
        with self.assertRaises(ValueError): protocol.Packet.decode(b"\0\x83\x07\x01\0")

    def test_bad_fsn(self):
        frames = protocol.wrap_opov1(protocol.Packet(0x8300, 1, bytes(1000)))
        decoder = protocol.StreamDecoder()
        decoder.feed(frames[0])
        bad = bytearray(frames[1]); bad[5] = 6
        with self.assertRaises(ValueError): decoder.feed(bad)

    def test_parameters(self):
        params = dict(device_type=4, sync_token=bytes(4), seq_start=254, chunk_size=1000, block_size=2500)
        for key, value in (("device_type", 260), ("chunk_size", -1), ("block_size", -1), ("chunk_size", 65532), ("seq_start", -1)):
            with self.subTest(key=key, value=value), self.assertRaises(ValueError):
                protocol.build_packets(bytes(5000), **(params | {key: value}))
        for size in (0, 4, 5, 15, 4097, 20000):
            with self.assertRaises(ValueError): protocol.wrap_opov1(protocol.Packet(1, 1, b"a"), size)
        with self.assertRaises(ValueError): protocol.encode_varint(-1)
        with self.assertRaises(ValueError): protocol.wrap_opov1(protocol.Packet(1, 1, bytes(65520)), 16)

    def test_packet_boundaries(self):
        for size in (1, 4559, 4560, 4561, 36479, 36480, 36481):
            tone = bytes(i % 256 for i in range(size))
            packets = protocol.build_packets(tone, device_type=4, sync_token=bytes(4), seq_start=254, chunk_size=4560, block_size=36480)
            collected = b"".join(packet.payload[4:] for packet in packets if packet.cmd == protocol.CMD_DATA)
            self.assertEqual(collected, tone)
            self.assertEqual([p.seq for p in packets[:3]], [254, 255, 0])
            for packet in packets:
                if packet.cmd == protocol.CMD_BLOCK_VERIFY:
                    offset, crc = struct.unpack("<II", packet.payload)
                    self.assertEqual(crc, zlib.crc32(tone[offset:offset + 36480]) & 0xFFFFFFFF)


class Socket:
    def __init__(self, chunks): self.chunks = list(chunks); self.sent = bytearray(); self.timeout = 15
    def gettimeout(self): return self.timeout
    def settimeout(self, value): self.timeout = value
    def recv(self, size): return self.chunks.pop(0) if self.chunks else b""
    def send(self, data): raise AssertionError("Must use sendall, not send")
    def sendall(self, data): self.sent.extend(data)


class Transport(unittest.TestCase):
    def test_wrong_sequence_ignored_and_sendall(self):
        stale = protocol.wrap_opov1(protocol.Packet(0x8302, 99, b"\0"))[0]
        valid = protocol.wrap_opov1(protocol.Packet(0x8302, 3, b"\0"))[0]
        sock = Socket([bytes([b]) for b in stale + valid])
        packet = protocol.Packet(0x302, 3, bytes(1000))
        with contextlib.redirect_stdout(io.StringIO()):
            uploader.send_packet(sock, packet, 660, 0, "test")
        self.assertEqual(sock.sent, b"".join(protocol.wrap_opov1(packet)))
        self.assertEqual(sock.timeout, 15)

    def test_empty_or_failed_status_rejected(self):
        for payload in (b"", b"\x01"):
            sock = Socket(protocol.wrap_opov1(protocol.Packet(0x8300, 7, payload)))
            with self.assertRaises((ValueError, RuntimeError)):
                uploader.wait_for_cfm(sock, 0x300, 7, protocol.StreamDecoder())

    def test_eof(self):
        with self.assertRaises(ConnectionError): uploader.drain_initial(Socket([]))
        with self.assertRaises(ConnectionError): uploader.wait_for_cfm(Socket([]), 0x300, 1, protocol.StreamDecoder())

    def test_sdp_resolves_before_native_socket(self):
        for native in (True, False):
            with self.subTest(native=native):
                sock = Mock()
                fake = types.SimpleNamespace(
                    find_service=Mock(return_value=[{"port": 15, "protocol": "RFCOMM"}]),
                    BluetoothSocket=Mock(return_value=sock), RFCOMM=1)
                factory = Mock(return_value=sock)
                sockets = types.SimpleNamespace(AF_BLUETOOTH=31, BTPROTO_RFCOMM=3,
                                                SOCK_STREAM=1, socket=factory) if native else types.SimpleNamespace()
                with patch.dict(sys.modules, bluetooth=fake), patch.object(uploader, "socket", sockets), contextlib.redirect_stdout(io.StringIO()):
                    self.assertIs(uploader.open_rfcomm_socket("00:11:22:33:44:55", uploader.DEFAULT_UUID, 0), sock)
                fake.find_service.assert_called_once_with(uuid=uploader.DEFAULT_UUID, address="00:11:22:33:44:55")
                sock.connect.assert_called_once_with(("00:11:22:33:44:55", 15))
                if native:
                    factory.assert_called_once_with(31, 1, 3)
                    fake.BluetoothSocket.assert_not_called()
                else:
                    fake.BluetoothSocket.assert_called_once_with(1)
                    factory.assert_not_called()

    def test_dry_run_no_bluetooth_and_auto_id(self):
        with patch.object(uploader, "open_rfcomm_socket", side_effect=AssertionError("No Bluetooth in dry run")), contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(uploader.main([str(ROOT / "examples/oneplus-buds4-fnaf.bin"), "--address", "00:11:22:33:44:55", "--apply"]), 0)


if __name__ == "__main__": unittest.main()
