#!/usr/bin/env python3
"""
Generates NovaLauncher's original pixel art with PIL (no game textures, no
third-party art). The outputs are committed next to this script; the patcher
only copies them, so CI does not need PIL.

    python3 patches/art/make_art.py

Outputs (all in this folder):
  nova_logo.png               in-app logo (replaces upstream's img_launcher.png)
  nova_icon_preview.png       preview of the launcher icon foreground
  ic_launcher_foreground.xml  adaptive icon foreground: pixel grass block (vector)
  ic_launcher_monochrome.xml  themed-icon silhouette of the same block (vector)

Everything is deterministic: re-running produces byte-identical files.
"""

import os
from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))

GRASS = [(0x3D, 0xC2, 0x1B), (0x34, 0xA8, 0x17), (0x48, 0xD2, 0x25), (0x2E, 0x9A, 0x14)]
DIRT = [(0x8A, 0x5A, 0x33), (0x7A, 0x4E, 0x2D), (0x6B, 0x42, 0x26), (0x96, 0x64, 0x3A)]
AMETHYST = [(0x7B, 0x4D, 0xFF), (0x6A, 0x3F, 0xE6), (0x94, 0x70, 0xFF), (0x5A, 0x33, 0xCC)]
OUTLINE = (0x0B, 0x0B, 0x0F)


def h(a, b, seed):
    x = (a * 73856093) ^ (b * 19349663) ^ (seed * 83492791)
    x &= 0xFFFFFFFF
    x ^= x >> 13
    x = (x * 0x5BD1E995) & 0xFFFFFFFF
    x ^= x >> 15
    return x & 0x7FFFFFFF


def shade(c, f):
    return tuple(max(0, min(255, round(v * f))) for v in c)


def iso_cube(grid, ox, oy, size, seed, top_pal, side_pal=None, lip=True):
    """Pixel-art isometric cube with a 2:1 slope.

    The top face is a diamond `2*size` wide and `size` tall whose top vertex is
    at (ox, oy); the two side faces are `size` pixels tall. Each face is
    textured from an 8x8 texel grid of palette colours picked by a hash, and
    shaded (top 100%, left 80%, right 60%).
    """
    n = 8
    W, H = len(grid[0]), len(grid)
    side_pal = side_pal or top_pal
    for py in range(H):
        for px in range(W):
            x = px + 0.5 - ox
            y = py + 0.5 - oy
            u = (x + 2 * y) / (2 * size)
            v = (2 * y - x) / (2 * size)
            col = None
            if 0 <= u < 1 and 0 <= v < 1:
                col = top_pal[h(int(u * n), int(v * n), seed) % 4]
            elif -size <= x < size:
                left = x < 0
                ty = y - (size + x / 2 if left else size - x / 2)
                if 0 <= ty < size:
                    i = min(n - 1, int(((x + size) if left else x) / size * n))
                    j = min(n - 1, int(ty / size * n))
                    face = 1 if left else 2
                    grassy = lip and j < 1 + (1 if h(i, 7, seed + face) % 3 == 0 else 0)
                    pal = top_pal if grassy else side_pal
                    col = shade(pal[h(i, j, seed * 3 + face) % 4], 0.80 if left else 0.60)
            if col is not None:
                grid[py][px] = col


def outline(grid):
    H, W = len(grid), len(grid[0])
    out = [row[:] for row in grid]
    for y in range(H):
        for x in range(W):
            if grid[y][x] is not None:
                continue
            for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
                nx, ny = x + dx, y + dy
                if 0 <= nx < W and 0 <= ny < H and grid[ny][nx] is not None:
                    out[y][x] = OUTLINE
                    break
    return out


def to_image(grid, scale):
    H, W = len(grid), len(grid[0])
    im = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    for y in range(H):
        for x in range(W):
            c = grid[y][x]
            if c is not None:
                im.putpixel((x, y), c + (255,))
    return im.resize((W * scale, H * scale), Image.NEAREST)


def grass_block_grid(size_px=32, edge=15):
    grid = [[None] * size_px for _ in range(size_px)]
    ox = size_px // 2
    oy = (size_px - 2 * edge) // 2
    iso_cube(grid, ox, oy, edge, 7, GRASS, DIRT, lip=True)
    return outline(grid)


def star(grid, cx, cy, r, color, core):
    for d in range(-r, r + 1):
        for (x, y) in ((cx + d, cy), (cx, cy + d)):
            if 0 <= y < len(grid) and 0 <= x < len(grid[0]):
                grid[y][x] = color
    for dx in (-1, 0, 1):
        for dy in (-1, 0, 1):
            if abs(dx) + abs(dy) <= 1:
                grid[cy + dy][cx + dx] = core


def logo_grid():
    S = 48
    grid = [[None] * S for _ in range(S)]
    # grass block, a little low and left so the nova star has room
    iso_cube(grid, 22, 14, 14, 11, GRASS, DIRT, lip=True)
    # small amethyst block resting at the right
    iso_cube(grid, 38, 30, 6, 21, AMETHYST, None, lip=False)
    grid = outline(grid)
    # the "nova": a pixel four-point star with a white core
    star(grid, 38, 9, 6, (0xA9, 0x8B, 0xFF), (0xFF, 0xFF, 0xFF))
    star(grid, 8, 8, 2, (0xFF, 0xE2, 0x7A), (0xFF, 0xE2, 0x7A))
    return grid


def vector_xml(grid, title, viewport=108, pixel=1.8, mono=False):
    """One <path> per colour; each horizontal run of pixels becomes one rect.

    32 px x 1.8dp = 57.6dp, so the block (corners included) stays inside the
    66dp safe zone of an adaptive icon whatever mask the launcher applies.
    """
    H, W = len(grid), len(grid[0])
    off_x = (viewport - W * pixel) / 2
    off_y = (viewport - H * pixel) / 2
    runs = {}
    for y in range(H):
        x = 0
        while x < W:
            c = grid[y][x]
            if c is None:
                x += 1
                continue
            key = (255, 255, 255) if mono else c
            x2 = x
            while x2 + 1 < W and grid[y][x2 + 1] is not None and \
                    ((255, 255, 255) if mono else grid[y][x2 + 1]) == key:
                x2 += 1
            runs.setdefault(key, []).append((x, y, x2 - x + 1))
            x = x2 + 1

    def f(v):
        s = f"{v:.2f}".rstrip("0").rstrip(".")
        return s or "0"

    lines = [
        '<?xml version="1.0" encoding="utf-8"?>',
        f"<!-- {title}: original NovaLauncher pixel art, generated by patches/art/make_art.py -->",
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"',
        f'    android:width="{viewport}dp"',
        f'    android:height="{viewport}dp"',
        f'    android:viewportWidth="{viewport}"',
        f'    android:viewportHeight="{viewport}">',
    ]
    for key in sorted(runs):
        d = "".join(
            f"M{f(off_x + x * pixel)},{f(off_y + y * pixel)}h{f(w * pixel)}v{f(pixel)}h{f(-w * pixel)}z"
            for x, y, w in runs[key])
        color = "#FF%02X%02X%02X" % key
        lines.append(f'    <path android:fillColor="{color}" android:pathData="{d}" />')
    lines.append("</vector>")
    return "\n".join(lines) + "\n"


def save_png(im, path):
    im.save(path, format="PNG", optimize=True)


def main():
    icon = grass_block_grid()
    save_png(to_image(icon, 12), os.path.join(HERE, "nova_icon_preview.png"))
    with open(os.path.join(HERE, "ic_launcher_foreground.xml"), "w", newline="\n") as fp:
        fp.write(vector_xml(icon, "NovaLauncher icon (pixel grass block)"))
    with open(os.path.join(HERE, "ic_launcher_monochrome.xml"), "w", newline="\n") as fp:
        fp.write(vector_xml(icon, "NovaLauncher icon, monochrome", mono=True))
    save_png(to_image(logo_grid(), 4), os.path.join(HERE, "nova_logo.png"))
    print("art written to", HERE)


if __name__ == "__main__":
    main()
