"""Shorten the monkey mark's pathData in the app's vector icons.

Why: Android stores each resource string with a 16-bit length, so a string over
32,767 characters is written as the literal "STRING_TOO_LARGE" (aapt2 only warns).
The traced mark was one ~64,000-character path, so on the phone every icon that
used it failed to load and the app crashed on launch (0.3.0 and 0.3.1, found
2026-12-20). Paparazzi reads the XML directly, so the screenshots never showed it.

This flattens the curves to points, drops points closer than TOL source units to
the outline (Ramer-Douglas-Peucker; the mark is ~3,655 units wide, so 1.5 units is
far below a pixel at bubble size), and writes short relative lines. The result
must stay under LIMIT characters; the script refuses otherwise.

    python3 tools/shorten-mark-path.py android/app/src/main/res/drawable/*.xml
"""
import re
import sys

TOL = 1.5
LIMIT = 30000


def tokens(d):
    return re.findall(r"[MCLZ]|-?\d+(?:\.\d+)?", d)


def contours(d):
    t = tokens(d)
    i = 0
    cur = None
    out = []
    pts = []
    while i < len(t):
        c = t[i]
        i += 1
        if c == "M":
            if pts:
                out.append(pts)
            x, y = float(t[i]), float(t[i + 1])
            i += 2
            pts = [(x, y)]
            cur = (x, y)
        elif c == "L":
            while i < len(t) and t[i] not in "MCLZ":
                cur = (float(t[i]), float(t[i + 1]))
                i += 2
                pts.append(cur)
        elif c == "C":
            while i < len(t) and t[i] not in "MCLZ":
                a = (float(t[i]), float(t[i + 1]))
                b = (float(t[i + 2]), float(t[i + 3]))
                e = (float(t[i + 4]), float(t[i + 5]))
                i += 6
                p0 = cur
                for k in range(1, 33):
                    s = k / 32  # 4 points left long curves visibly faceted (28x art, 0.6.5)
                    u = 1 - s
                    pts.append((
                        u**3 * p0[0] + 3 * u * u * s * a[0] + 3 * u * s * s * b[0] + s**3 * e[0],
                        u**3 * p0[1] + 3 * u * u * s * a[1] + 3 * u * s * s * b[1] + s**3 * e[1],
                    ))
                cur = e
        elif c == "Z":
            pass
    if pts:
        out.append(pts)
    return out


def rdp(pts, tol):
    if len(pts) < 3:
        return pts
    keep = [False] * len(pts)
    keep[0] = keep[-1] = True
    stack = [(0, len(pts) - 1)]
    while stack:
        a, b = stack.pop()
        ax, ay = pts[a]
        bx, by = pts[b]
        dx, dy = bx - ax, by - ay
        n = (dx * dx + dy * dy) ** 0.5 or 1e-9
        best, bi = 0, -1
        for j in range(a + 1, b):
            px, py = pts[j]
            dist = abs(dy * (px - ax) - dx * (py - ay)) / n
            if dist > best:
                best, bi = dist, j
        if best > tol:
            keep[bi] = True
            stack += [(a, bi), (bi, b)]
    return [p for p, k in zip(pts, keep) if k]


def shorten(d):
    parts = []
    for c in contours(d):
        # Closed outline: split in half so RDP keeps both "ends".
        h = len(c) // 2
        simple = rdp(c[: h + 1], TOL)[:-1] + rdp(c[h:], TOL)
        ix = [(round(x), round(y)) for x, y in simple]
        s = f"M{ix[0][0]},{ix[0][1]}l"
        prev = ix[0]
        steps = []
        for p in ix[1:]:
            if p == prev:
                continue
            steps.append(f"{p[0] - prev[0]},{p[1] - prev[1]}")
            prev = p
        parts.append(s + " ".join(steps) + "Z")
    return "".join(parts)


for path in sys.argv[1:]:
    xml = open(path).read()
    changed = False

    def fix(m):
        global changed
        d = m.group(1)
        if len(d) < LIMIT:
            return m.group(0)
        short = shorten(d)
        if len(short) >= LIMIT:
            raise SystemExit(f"{path}: still {len(short)} characters")
        changed = True
        print(f"{path}: {len(d)} -> {len(short)} characters")
        return f'android:pathData="{short}"'

    xml = re.sub(r'android:pathData="([^"]+)"', fix, xml)
    if changed:
        open(path, "w").write(xml)
