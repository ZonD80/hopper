#!/usr/bin/env python3
"""Build a classic BMP .ico (16/32/48/256) that NSIS and windres both accept."""
import struct
import subprocess
import sys
import tempfile
from pathlib import Path

SIZES = (16, 32, 48, 256)


def bmp_pixels(path):
    data = Path(path).read_bytes()
    if data[:2] != b"BM":
        raise SystemExit(f"{path} is not a BMP")
    offset = struct.unpack_from("<I", data, 10)[0]
    width, height = struct.unpack_from("<ii", data, 18)
    planes, bpp = struct.unpack_from("<HH", data, 26)
    if planes != 1 or bpp != 24 or width <= 0 or height == 0:
        raise SystemExit(f"{path}: need a 24-bit BMP, got {width}x{height} {bpp}bpp")
    bottom_up = height > 0
    height = abs(height)
    stride = ((width * 3 + 3) // 4) * 4
    rows = []
    for y in range(height):
        start = offset + y * stride
        row = data[start : start + width * 3]
        pixels = bytearray()
        for i in range(0, len(row), 3):
            b, g, r = row[i : i + 3]
            pixels += bytes((b, g, r, 255))
        rows.append(pixels)
    if bottom_up:
        rows.reverse()
    # ICO XOR bitmap is bottom-up.
    rows.reverse()
    return width, height, b"".join(rows)


def ico_image(width, height, xor):
    mask_stride = ((width + 31) // 32) * 4
    mask = b"\x00" * (mask_stride * height)
    header = struct.pack(
        "<IIIHHIIIIII",
        40,
        width,
        height * 2,
        1,
        32,
        0,
        len(xor) + len(mask),
        0,
        0,
        0,
        0,
    )
    return header + xor + mask


def main():
    src, dest = sys.argv[1], sys.argv[2]
    images = []
    with tempfile.TemporaryDirectory() as tmp:
        for size in SIZES:
            png = Path(tmp) / f"{size}.png"
            bmp = Path(tmp) / f"{size}.bmp"
            subprocess.check_call(
                ["sips", "-z", str(size), str(size), src, "--out", str(png)],
                stdout=subprocess.DEVNULL,
            )
            subprocess.check_call(
                ["sips", "-s", "format", "bmp", str(png), "--out", str(bmp)],
                stdout=subprocess.DEVNULL,
            )
            width, height, xor = bmp_pixels(bmp)
            blob = ico_image(width, height, xor)
            entry_w = 0 if width >= 256 else width
            entry_h = 0 if height >= 256 else height
            images.append((entry_w, entry_h, blob))

    out = bytearray(struct.pack("<HHH", 0, 1, len(images)))
    offset = 6 + 16 * len(images)
    directory = bytearray()
    body = bytearray()
    for entry_w, entry_h, blob in images:
        directory += struct.pack(
            "<BBBBHHII", entry_w, entry_h, 0, 0, 1, 32, len(blob), offset
        )
        body += blob
        offset += len(blob)
    Path(dest).write_bytes(out + directory + body)


if __name__ == "__main__":
    main()
