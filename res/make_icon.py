"""Generates res/screenlens.ico directly from the v1 ScreenLens vector icon geometry."""
import math, os, struct, zlib

def png_bytes(rgba, w, h):
    def chunk(tag, data):
        return struct.pack('>I', len(data)) + tag + data + struct.pack('>I', zlib.crc32(tag + data) & 0xffffffff)
    raw = bytearray()
    for y in range(h):
        raw.append(0)
        raw.extend(rgba[y * w * 4:(y + 1) * w * 4])
    ihdr = struct.pack('>IIBBBBB', w, h, 8, 6, 0, 0, 0)
    return b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', ihdr) + chunk(b'IDAT', zlib.compress(bytes(raw), 9)) + chunk(b'IEND', b'')

def inside_rounded_rect(x, y, x0, y0, x1, y1, r):
    cx = min(max(x, x0 + r), x1 - r)
    cy = min(max(y, y0 + r), y1 - r)
    return (x - cx) ** 2 + (y - cy) ** 2 <= r * r

def sample_icon(vx, vy):
    # Rounded dark obsidian tile matching ScreenLens v1/v2 (#0B1019)
    if not inside_rounded_rect(vx, vy, 4, 4, 104, 104, 24):
        return (0, 0, 0, 0)
    bg = (11, 16, 25, 255)
    teal = (59, 224, 206, 255)
    violet = (139, 124, 255, 255)
    # 4 corner brackets (matching ic_launcher_foreground.xml scaled slightly bolder for crisp 16-32px)
    def in_bracket():
        # Top-left
        if 19 <= vx <= 36 and 19 <= vy <= 27: return True
        if 19 <= vx <= 27 and 19 <= vy <= 36: return True
        # Top-right
        if 72 <= vx <= 89 and 19 <= vy <= 27: return True
        if 81 <= vx <= 89 and 19 <= vy <= 36: return True
        # Bottom-left
        if 19 <= vx <= 36 and 81 <= vy <= 89: return True
        if 19 <= vx <= 27 and 72 <= vy <= 89: return True
        # Bottom-right
        if 72 <= vx <= 89 and 81 <= vy <= 89: return True
        if 81 <= vx <= 89 and 72 <= vy <= 89: return True
        return False
    # Scan lines (#8B7CFF)
    if 51.0 <= vy <= 57.0 and ((28 <= vx <= 42) or (66 <= vx <= 80)):
        return violet
    # Lens ring (#3BE0CE)
    d = math.hypot(vx - 54.0, vy - 54.0)
    if 10.5 <= d <= 19.5:
        return teal
    if in_bracket():
        return teal
    return bg

def render(size):
    out = bytearray(size * size * 4)
    ss = 3
    for y in range(size):
        for x in range(size):
            r = g = b = a = 0
            for sy in range(ss):
                for sx in range(ss):
                    vx = ((x + (sx + 0.5) / ss) / size) * 108.0
                    vy = ((y + (sy + 0.5) / ss) / size) * 108.0
                    pr, pg, pb, pa = sample_icon(vx, vy)
                    r += pr * pa
                    g += pg * pa
                    b += pb * pa
                    a += pa
            div = ss * ss
            idx = (y * size + x) * 4
            if a > 0:
                out[idx] = int(r / a)
                out[idx + 1] = int(g / a)
                out[idx + 2] = int(b / a)
                out[idx + 3] = int(a / div)
    return bytes(out)

sizes = [16, 24, 32, 48, 64, 128, 256]
images = [(s, png_bytes(render(s), s, s)) for s in sizes]
out_path = os.path.join(os.path.dirname(__file__), 'screenlens.ico')
header = struct.pack('<HHH', 0, 1, len(images))
offset = 6 + 16 * len(images)
entries = bytearray()
blobs = bytearray()
for s, data in images:
    bw = 0 if s == 256 else s
    entries.extend(struct.pack('<BBBBHHII', bw, bw, 0, 0, 1, 32, len(data), offset))
    blobs.extend(data)
    offset += len(data)
with open(out_path, 'wb') as f:
    f.write(header + bytes(entries) + bytes(blobs))
print(f'Wrote {out_path} ({os.path.getsize(out_path)} bytes)')
