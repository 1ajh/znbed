"""Packs Lawnicons (https://github.com/LawnchairLauncher/lawnicons, Apache License 2.0) into one small file.

    pip install fonttools
    python tools/lawnicons.py <lawnicons checkout> app/src/main/assets/line.bin

File, all numbers big-endian: count of keys (4 bytes), count of icons (4), then sorted 5-byte keys, then a 2-byte icon
number per key, then each icon's length (2), then the icons. A key is the start of the SHA-1 of a package name, or of
"package/activity" where a package has several icons. See LineIcons.kt for how an icon is drawn.
"""
import hashlib, re, struct, sys, pathlib
import xml.etree.ElementTree as ET
from collections import Counter, defaultdict
from fontTools.pens.basePen import BasePen
from fontTools.svgLib.path import SVGPath
from fontTools.svgLib.path.parser import parse_path
from fontTools.svgLib.path.shapes import PathBuilder

STEPS = 2  # per unit of the 192-unit canvas
MOVE, LINE, CURVE, CLOSE, CIRCLE, END = range(6)


def number(v):
    """Small whole numbers in one byte, others in two or three."""
    z = v * 2 if v >= 0 else -v * 2 - 1
    out = bytearray()
    while z > 127:
        out.append(z & 127 | 128); z >>= 7
    out.append(z)
    return bytes(out)


class Pen(BasePen):
    def __init__(self):
        super().__init__(None); self.out = bytearray(); self.at = (0, 0)

    def put(self, op, *points):
        self.out.append(op)
        for p in points:
            q = tuple(round(c * STEPS) for c in p)
            self.out += number(q[0] - self.at[0]) + number(q[1] - self.at[1]); self.at = q

    def _moveTo(self, p): self.put(MOVE, p)
    def _lineTo(self, p): self.put(LINE, p)
    def _curveToOne(self, a, b, c): self.put(CURVE, a, b, c)
    def _closePath(self): self.out.append(CLOSE)
    def _endPath(self): pass


def style(el, inherited):
    s = dict(inherited)
    for k in ("fill", "stroke", "stroke-width"):
        if el.get(k) is not None: s[k] = el.get(k)
    for part in (el.get("style") or "").split(";"):
        if ":" in part:
            k, v = part.split(":", 1); s[k.strip()] = v.strip()
    return s


def icon(file):
    root = ET.parse(file).getroot()
    if (root.get("viewBox") or "0 0 192 192").split()[:4] != ["0", "0", "192", "192"]: raise ValueError("odd canvas")
    out = bytearray()

    def walk(el, inherited):
        s = style(el, inherited)
        tag = el.tag.split("}")[-1]
        if el.get("transform") or tag in ("defs", "clipPath", "mask", "use"): raise ValueError("unusual drawing")
        if tag in ("svg", "g"):
            for child in el: walk(child, s)
            return
        fill, line = s.get("fill", "#000") != "none", s.get("stroke", "none") != "none"
        if not (fill or line): return
        width = round(float(s.get("stroke-width", 1)) * 4) if line else 0
        body = bytearray()
        if tag == "circle":
            p = Pen(); p.put(CIRCLE, (float(el.get("cx", 0)), float(el.get("cy", 0))))
            body = p.out + number(round(float(el.get("r")) * STEPS))
        else:
            b = PathBuilder(); b.add_path_from_element(el)
            for d, t in zip(b.paths, b.transforms):
                p = Pen(); parse_path(d, p); body += p.out
        # First byte: line width in quarter units; 255 is filled. Both: two drawings.
        if fill: out.extend(bytes([255]) + body + bytes([END]))
        if line: out.extend(bytes([min(width, 254)]) + body + bytes([END]))

    walk(root, {})
    return bytes(out)


def main(source, target):
    source = pathlib.Path(source)
    wanted = defaultdict(dict)
    for item in ET.parse(source / "app/assets/appfilter.xml").getroot().iter("item"):
        m = re.fullmatch(r"ComponentInfo\{([^/]+)/([^}]*)\}", item.get("component") or "")
        if m and item.get("drawable"): wanted[m[1]][m[2]] = item.get("drawable")
    icons, bad = {}, Counter()
    for name in {d for acts in wanted.values() for d in acts.values()}:
        file = source / "svgs" / (name + ".svg")
        try: icons[name] = icon(file)
        except Exception as e: bad[type(e).__name__ + " " + str(e)[:40]] += 1
    keys = {}
    for package, acts in wanted.items():
        usual = Counter(acts.values()).most_common(1)[0][0]
        if usual in icons: keys[package] = usual
        for activity, name in acts.items():
            if name != usual and name in icons: keys[package + "/" + (package + activity if activity.startswith(".") else activity)] = name
    order = sorted(set(keys.values()), key=lambda n: icons[n])
    place = {n: i for i, n in enumerate(order)}
    hashed = sorted((hashlib.sha1(k.encode()).digest()[:5], place[n]) for k, n in keys.items())
    assert len({h for h, _ in hashed}) == len(hashed)
    data = struct.pack(">II", len(hashed), len(order)) + b"".join(h for h, _ in hashed) + b"".join(struct.pack(">H", i) for _, i in hashed)
    data += b"".join(struct.pack(">H", len(icons[n])) for n in order) + b"".join(icons[n] for n in order)
    pathlib.Path(target).write_bytes(data)
    print(len(hashed), "keys", len(order), "icons", len(data), "bytes; skipped", dict(bad.most_common(8)))


main(*sys.argv[1:])
