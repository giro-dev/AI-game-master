#!/usr/bin/env python3
"""Generates the semi-realistic floors and walls of the fantasy-3d pack. Needs: pip install pillow numpy

    python3 build_textures.py output_dir [name...]

Every floor is a square that repeats seamlessly and covers 8 cells. Every wall is a strip that repeats
along its length: 8 cells long and as tall as the wall is thick. Light comes from the top left, as in
render_models.py. Contrast is kept low on purpose, so tokens and furniture stand out.
"""
import math
import pathlib
import sys

import numpy as np
from PIL import Image, ImageDraw

N = 1024
CELL = N // 8
yy, xx = np.mgrid[0:N, 0:N]


def noise(cx, cy, seed, height=N):
    grid = np.random.default_rng(seed).uniform(-1, 1, (cy, cx))

    def axis(n, size):
        t = np.arange(size) / size * n
        i = t.astype(int)
        f = t - i
        return i, (i + 1) % n, f * f * f * (f * (f * 6 - 15) + 10)

    i, i2, fx = axis(cx, N)
    j, j2, fy = axis(cy, height)
    top = grid[j][:, i] * (1 - fx) + grid[j][:, i2] * fx
    low = grid[j2][:, i] * (1 - fx) + grid[j2][:, i2] * fx
    return top * (1 - fy)[:, None] + low * fy[:, None]


def fbm(base, octaves, seed, ax=1, ay=1, gain=.5, height=N):
    total, weight, norm = 0, 1, 0
    for o in range(octaves):
        n = base * 2 ** o
        total = total + weight * noise(min(N, n * ax), max(1, min(height, n * ay)), seed + o, height)
        norm += weight
        weight *= gain
    return total / norm


def blur(a, r):
    fy, fx = np.fft.fftfreq(a.shape[0]), np.fft.fftfreq(a.shape[1])
    kernel = np.exp(-2 * (math.pi * r) ** 2 * (fy[:, None] ** 2 + fx[None] ** 2))
    return np.fft.ifft2(np.fft.fft2(a) * kernel).real


def light(h, strength, occlusion=.8):
    """Shades a height map: slopes facing the top left are lit, hollows get darker."""
    dx = (np.roll(h, -1, 1) - np.roll(h, 1, 1)) * strength
    dy = (np.roll(h, -1, 0) - np.roll(h, 1, 0)) * strength
    sun = np.array([-.45, -.5, .74])
    sun /= np.linalg.norm(sun)
    lit = (-dx * sun[0] - dy * sun[1] + sun[2]) / np.sqrt(dx * dx + dy * dy + 1)
    return np.clip(lit / sun[2], .25, 1.5) * np.clip(1 + (h - blur(h, 11)) * occlusion, .55, 1.2)


def rgb(code):
    return np.array([int(code[i:i + 2], 16) for i in (1, 3, 5)], float)


def mix(a, b, t):
    t = np.clip(t, 0, 1)[..., None]
    return a * (1 - t) + b * t


def soft(t):
    t = np.clip(t, 0, 1)
    return t * t * (3 - 2 * t)


# ── Floors ───────────────────────────────────────────────────────────────

def planks(seed, dark, pale, grey):
    r = np.random.default_rng(seed)
    widths = r.uniform(.8, 1.25, 26)
    edges = np.round(np.cumsum(widths) / widths.sum() * N).astype(int)
    seam, tone, aged, shift, nails = (np.zeros((N, N)) for _ in range(5))
    top = 0
    last = None
    for bottom in edges:
        # Boards of 2 to 4 cells whose joints do not line up with the row above.
        while True:
            count = r.integers(3, 5)
            cuts = (r.integers(0, N) + np.cumsum(np.append(0, r.uniform(.8, 1.2, count - 1) * N / count))).astype(int) % N
            if last is None or min(min(abs(a - b), N - abs(a - b)) for a in cuts for b in last) > CELL * .35:
                break
        last = cuts
        cuts = np.sort(cuts)
        x = np.arange(N)
        board = np.searchsorted(cuts, x, side='right') % count
        ends = np.min([np.minimum(abs(x - c), N - abs(x - c)) for c in cuts], 0)
        y = np.arange(bottom - top)
        side = np.minimum(y, bottom - top - 1 - y)
        rows = slice(top, bottom)
        seam[rows] = np.minimum(side[:, None], ends[None] + .5)
        tone[rows], aged[rows], shift[rows] = r.uniform(-1, 1, count)[board], r.uniform(0, 1, count)[board], r.integers(0, N, count)[board]
        for c in cuts:
            for px in (c - 7, c + 7):
                for py in (top + (bottom - top) * .25, top + (bottom - top) * .75):
                    dx = np.minimum(abs(xx - px), N - abs(xx - px))
                    nails = np.maximum(nails, np.clip(2.1 - np.hypot(dx, yy - py), 0, 1))
        top = bottom
    grain = fbm(3, 5, seed + 50, 1, 26, .6)[(yy + shift.astype(int) * 7) % N, (xx + shift.astype(int)) % N]
    swirl = fbm(3, 3, seed + 70, 1, 5)[(yy + shift.astype(int) * 3) % N, (xx + shift.astype(int)) % N]
    rings = np.sin((grain * 4 + swirl * 9) * 3.1)
    fibre = fbm(12, 3, seed + 90, 1, 40)
    worn = fbm(4, 4, seed + 120)
    face = soft((seam + .6) / 3.2)
    color = mix(rgb(dark), rgb(pale), .5 + tone * .3 + rings * .13 + grain * .4)
    color = mix(color, rgb(grey), aged * .4 + worn * .5)
    color *= (.55 + .45 * face)[..., None] * (1 + fibre * .16 + worn * .1)[..., None]
    height = face * .5 + rings * .05 + fibre * .14 + tone * .06 - nails * .3
    return color * light(height, 1.9)[..., None] * (1 - nails * .45)[..., None]


def cells(points, warp, seed):
    """Which stone each pixel belongs to, and how far it is from the next one."""
    wx, wy = xx + fbm(8, 4, seed) * warp, yy + fbm(8, 4, seed + 9) * warp
    near, second, index = np.full((N, N), 1e9), np.full((N, N), 1e9), np.zeros((N, N), int)
    for n, (px, py) in enumerate(points):
        dx, dy = abs(wx - px) % N, abs(wy - py) % N
        dx, dy = np.minimum(dx, N - dx), np.minimum(dy, N - dy)
        d = np.maximum(dx, dy) * .6 + np.hypot(dx, dy) * .4
        closer = d < near
        second = np.where(closer, near, np.minimum(second, d))
        index = np.where(closer, n, index)
        near = np.where(closer, d, near)
    return index, second - near


def cracks(r, count):
    layer = Image.new('L', (N, N))
    d = ImageDraw.Draw(layer)
    for _ in range(count):
        x, y, a = r.integers(0, N), r.integers(0, N), r.uniform(0, 6.28)
        path = [(x, y)]
        for _ in range(r.integers(5, 11)):
            a += r.normal(0, .55)
            x, y = x + math.cos(a) * 11, y + math.sin(a) * 11
            path.append((x, y))
        for ox in (-N, 0, N):
            for oy in (-N, 0, N):
                d.line([(px + ox, py + oy) for px, py in path], fill=255, width=1)
    return np.asarray(layer, float) / 255


def flagstones():
    r = np.random.default_rng(8)
    points = [((i + .5 * (j % 2) + r.uniform(.2, .8)) * CELL % N, (j + r.uniform(.25, .75)) * CELL) for j in range(8) for i in range(8)]
    index, gap = cells(points, 18, 30)
    tone = r.uniform(-1, 1, (64, 3))[index]
    stone = soft((gap - 1) / 9)
    rough, pits = fbm(12, 6, 60, gain=.62), np.clip(fbm(40, 3, 66) - .45, 0, 1) * 2
    crack = cracks(r, 26) * (stone > .9)
    height = stone * .8 + rough * .34 * stone - pits * .3 * stone - crack * .3 + tone[..., 2] * .05
    color = mix(rgb('#6f6b66'), rgb('#948b7f'), .5 + tone[..., 0] * .35 + rough * .6)
    color = mix(color, rgb('#6c747a'), tone[..., 1] * .35)
    joint = mix(rgb('#4b4238'), rgb('#525a3a'), fbm(6, 4, 100) * 1.6 + .25)
    color = mix(joint, color, stone)
    moss = np.clip(fbm(5, 5, 130) * 2 - .8, 0, 1) * np.clip(1.2 - gap / 45, 0, 1)
    color = mix(color, rgb('#5a6440'), moss * .5)
    return color * (light(height, 2.0) * (1 - crack * .35))[..., None]


def slabs():
    r = np.random.default_rng(12)
    size = CELL
    column, row = xx // size, yy // size
    tone = r.uniform(-1, 1, (8, 8, 2))[row, column]
    edge = np.minimum(np.minimum(xx % size, size - 1 - xx % size), np.minimum(yy % size, size - 1 - yy % size))
    face = soft((edge + .5) / 3)
    ox, oy = (column * 211 + row * 97) % N, (row * 173 + column * 59) % N
    cloud = fbm(5, 5, 20)[(yy + oy) % N, (xx + ox) % N]
    # Veins follow the zero line of a noise, which draws long thin curves.
    vein = np.clip(1 - np.abs(fbm(3, 5, 40)[(yy + oy) % N, (xx + ox) % N]) / .02, 0, 1) * np.clip(cloud + .5, 0, 1)
    pale = (column + row) % 2 * 1.0
    color = mix(rgb('#a29b90'), rgb('#c3bbad'), pale * .75 + cloud * .5 + tone[..., 0] * .15)
    color = mix(color, rgb('#7d766e'), vein * .5)
    color = mix(rgb('#625b52'), color, .25 + .75 * face)
    return color * light(face * .35 + fbm(24, 3, 90) * .05, 1.4)[..., None]


def pebbles(r, count, sizes, chances, rise):
    bump, cover, tone = np.zeros((N, N)), np.zeros((N, N)), np.zeros((N, N))
    for _ in range(count):
        size = r.choice(sizes, p=chances) * r.uniform(.8, 1.2)
        cx, cy, a, flat = r.integers(0, N), r.integers(0, N), r.uniform(0, math.pi), r.uniform(.55, .95)
        s = int(size * 1.6) + 1
        y, x = np.mgrid[-s:s + 1, -s:s + 1]
        u, v = x * math.cos(a) + y * math.sin(a), (y * math.cos(a) - x * math.sin(a)) / flat
        wobble = 1 + .16 * np.sin(np.arctan2(v, u) * 3 + a * 5)
        dome = np.sqrt(np.clip(1 - (u * u + v * v) / (size * wobble) ** 2, 0, 1))
        rows, columns, inside = (cy + y) % N, (cx + x) % N, dome > 0
        bump[rows[inside], columns[inside]] = np.minimum(dome[inside], .75) * size * rise
        cover[rows[inside], columns[inside]] = np.clip(dome[inside] * 2.5, 0, 1)
        tone[rows[inside], columns[inside]] = r.uniform(0, 1)
    return bump, cover, tone


def earth():
    r = np.random.default_rng(5)
    clods, large = fbm(6, 7, 10, gain=.62), fbm(3, 4, 30)
    bump, cover, tone = pebbles(r, 520, [2, 3, 5, 8], [.5, .32, .14, .04], .1)
    color = mix(rgb('#5a4530'), rgb('#806547'), .5 + clods * .55 + large * .45)
    color = mix(color, rgb('#4c3b2a'), -large * 1.2 - .25)
    color = mix(color, mix(rgb('#6a5f52'), rgb('#8d8171'), tone), cover * .7)
    return color * light(clods * 1.3 + bump, 1.5)[..., None]


def cave():
    r = np.random.default_rng(15)
    ridge = 1 - np.abs(fbm(5, 6, 40, gain=.55)) * 2
    rough, large = fbm(10, 6, 60, gain=.62), fbm(3, 3, 80)
    bump, cover, tone = pebbles(r, 340, [3, 5, 9, 13], [.5, .3, .15, .05], .1)
    color = mix(rgb('#47413b'), rgb('#6d655c'), .4 + rough * .6 + large * .4 + (ridge - .6) * .5)
    color = mix(color, rgb('#4b5150'), large * .8)
    color = mix(color, mix(rgb('#57504a'), rgb('#7a7168'), tone), cover * .7)
    return color * light(ridge * 1.5 + rough * .7 + bump, 1.6)[..., None]


def sand():
    drift, fine = fbm(3, 4, 20), fbm(60, 3, 30)
    ripple = np.sin(2 * math.pi * (yy / N * 40 + fbm(3, 4, 40) * 2.6 + xx / N * 3))
    strength = np.clip(.5 + fbm(3, 3, 50), .1, 1)
    bump, cover, _ = pebbles(np.random.default_rng(3), 60, [2, 4], [.8, .2], .1)
    color = mix(rgb('#a98c5f'), rgb('#c8ad7d'), .5 + drift * .5 + ripple * strength * .16 + fine * .25)
    color = mix(color, rgb('#8a7a63'), cover * .8)
    return color * light(ripple * strength * .2 + drift + fine * .1 + bump, 1.1)[..., None]


def snow():
    drift, mid, fine = fbm(3, 5, 20), fbm(8, 5, 25), fbm(70, 3, 30)
    color = mix(rgb('#b9c6d2'), rgb('#e4eaee'), .55 + drift * .5 + mid * .3)
    return color * light(drift * 5 + mid * 1.6 + fine * .07, 1.0, .06)[..., None]


def grass():
    r = np.random.default_rng(6)
    density, dry = fbm(5, 5, 20), fbm(3, 4, 44)
    scale = 2
    ground = Image.new('RGB', (N * scale, N * scale), (52, 56, 32))
    d = ImageDraw.Draw(ground)
    count = 82000
    for n, (x, y) in enumerate(r.integers(0, N, (count, 2))):
        layer = n / count
        length = (5 + r.random() * 10) * (1 + density[y, x] * .4)
        a, bend = r.uniform(0, 2 * math.pi), r.normal(0, .5)
        color = np.array([70, 86, 42]) * (1 - layer) + np.array([116, 132, 70]) * layer
        color = color * (1 + density[y, x] * .18 + r.normal(0, .1))
        straw = min(.45, max(0, dry[y, x] * .9 - .1 + r.normal(0, .1)))
        color = np.clip(color * (1 - straw) + np.array([134, 124, 78]) * straw, 0, 255)
        blade = [(x + math.cos(a + bend * t) * length * t, y + math.sin(a + bend * t) * length * t) for t in (0, .5, 1)]
        for ox in (0, -N) if x > N - 20 else (0, N) if x < 20 else (0,):
            for oy in (0, -N) if y > N - 20 else (0, N) if y < 20 else (0,):
                line = [((u + ox) * scale, (v + oy) * scale) for u, v in blade]
                if layer > .4:
                    d.line([(u + 2, v + 3) for u, v in line], fill=tuple(int(c * .66) for c in color), width=3)
                d.line(line, fill=tuple(int(c) for c in color), width=3)
    return np.asarray(ground.resize((N, N), Image.LANCZOS), float)


# ── Walls ────────────────────────────────────────────────────────────────

def strip(height):
    y, x = np.mgrid[0:height, 0:N]
    return y, x


def timber():
    height = 40
    y, x = strip(height)
    r = np.random.default_rng(4)
    cuts = np.array([0, 330, 700])
    beam = np.searchsorted(cuts, x, side='right') - 1
    ends = np.min([np.minimum(abs(x - c), N - abs(x - c)) for c in cuts], 0)
    grain, fibre = fbm(3, 4, 10, 1, 4, .6, height), fbm(12, 3, 30, 1, 3, .5, height)
    split = np.clip(1 - np.abs(noise(6, 3, 50, height)) / .05, 0, 1) * np.clip(fbm(4, 2, 55, 1, 1, .5, height) * 3, 0, 1)
    face = soft((ends + .5) / 3)
    color = mix(rgb('#4a3524'), rgb('#6d5138'), .5 + grain * .8 + r.uniform(-.25, .25, 3)[beam])
    color = mix(color, rgb('#6a6156'), fbm(4, 3, 70, 1, 1, .5, height) * .6)
    round_ = np.sin(math.pi * (y + .5) / height) ** .5
    shade = light(round_ * 5 + fibre * .3 + grain * .5 + face * .6 - split * .8, .9, .15)
    return color * (shade * (1 - split * .35) * (.6 + .4 * face))[..., None]


def masonry():
    height = 40
    y, x = strip(height)
    r = np.random.default_rng(9)
    joint, tone, warm = np.full((height, N), 99.0), np.zeros((height, N)), np.zeros((height, N))
    split = 19 + np.round(noise(9, 1, 3, height) * 2)
    for course, inside in enumerate((y < split, y >= split)):
        widths = r.uniform(.7, 1.4, 22)
        cuts = np.round(np.cumsum(widths) / widths.sum() * N).astype(int) % N
        cuts = np.sort((cuts + course * 23) % N)
        block = np.searchsorted(cuts, np.arange(N), side='right') % 22
        ends = np.min([np.minimum(abs(np.arange(N) - c), N - abs(np.arange(N) - c)) for c in cuts], 0)
        joint = np.where(inside, np.minimum(np.abs(y - split), ends[None]), joint)
        tone, warm = np.where(inside, r.uniform(-1, 1, 22)[block][None], tone), np.where(inside, r.uniform(-1, 1, 22)[block][None], warm)
    face, rough = soft((joint + .3) / 3.5), fbm(2, 5, 60, 22, 1, .62, height)
    color = mix(rgb('#625e5a'), rgb('#8b847a'), .5 + tone * .4 + rough * .6)
    color = mix(color, rgb('#666d72'), warm * .3)
    color = mix(rgb('#38322c'), color, face)
    return color * light(face * .9 + rough * .5, 1.7, .4)[..., None]


def rock():
    height = 56
    y, _ = strip(height)
    ridge = 1 - np.abs(fbm(1, 5, 40, 16, 1, .55, height)) * 2
    rough = fbm(2, 5, 60, 18, 1, .6, height)
    color = mix(rgb('#3a3531'), rgb('#625a51'), .45 + rough * .7 + (ridge - .5) * .5)
    return color * light(ridge * 1.6 + rough * .8, 1.7, .3)[..., None]


TEXTURES = {
    'floors/wood': lambda: planks(3, '#5c422b', '#8a6a48', '#75695a'),
    'floors/dark_wood': lambda: planks(21, '#3d2d22', '#614a38', '#574f47'),
    'floors/stone': flagstones, 'floors/marble': slabs, 'floors/dirt': earth, 'floors/cave': cave,
    'floors/sand': sand, 'floors/snow': snow, 'floors/grass': grass,
    'walls/timber': timber, 'walls/masonry': masonry, 'walls/rock': rock,
}


def main(output, *only):
    for name, build in TEXTURES.items():
        if only and name.split('/')[1] not in only:
            continue
        path = pathlib.Path(output) / f'{name}.jpg'
        path.parent.mkdir(parents=True, exist_ok=True)
        Image.fromarray(np.clip(build(), 0, 255).astype('uint8')).save(path, quality=84, optimize=True)


if __name__ == '__main__':
    main(*sys.argv[1:])
