#!/usr/bin/env python3
"""Draws the images of the cthulhu-1920 pack. Needs: pip install cairosvg pillow numpy

Only for this pack: any PNG or JPEG with the right proportions works, whatever it was made with.
"""
import io
import math
import pathlib
import random

import cairosvg
import numpy as np
from PIL import Image

OUT = pathlib.Path(__file__).resolve().parents[2] / 'master-server/src/main/resources/scene-packs/cthulhu-1920'
CELL = 160  # pixels per cell; the map uses at most 100

INK = '#1a1512'


# ── SVG helpers. One unit is one cell; the back of every prop is at the top. ──

def box(x, y, w, h, fill, r=0.05, stroke=INK, sw=0.025, extra=''):
    return f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="{r}" fill="{fill}" stroke="{stroke}" stroke-width="{sw}" {extra}/>'


def disc(x, y, r, fill, stroke=INK, sw=0.02, extra=''):
    return f'<circle cx="{x}" cy="{y}" r="{r}" fill="{fill}" stroke="{stroke}" stroke-width="{sw}" {extra}/>'


def line(x1, y1, x2, y2, color=INK, w=0.03, extra=''):
    return f'<line x1="{x1}" y1="{y1}" x2="{x2}" y2="{y2}" stroke="{color}" stroke-width="{w}" stroke-linecap="round" {extra}/>'


def path(d, fill='none', stroke=INK, sw=0.025, extra=''):
    return f'<path d="{d}" fill="{fill}" stroke="{stroke}" stroke-width="{sw}" stroke-linejoin="round" {extra}/>'


def glow(x, y, r, color, opacity=0.55):
    return ''.join(f'<circle cx="{x}" cy="{y}" r="{r * k}" fill="{color}" opacity="{opacity * (1 - k) + 0.06}"/>'
                   for k in (1, .8, .6, .4))


def gloss(x, y, w, h, r=0.05, o=0.16):
    """Light from the top left."""
    return f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="{r}" fill="url(#gloss)" opacity="{o * 4}"/>'


def save(name, w, h, body):
    svg = (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {w} {h}">'
           '<defs><linearGradient id="gloss" x1="0" y1="0" x2="0.4" y2="1"><stop offset="0" stop-color="#fff" stop-opacity=".45"/>'
           '<stop offset=".5" stop-color="#fff" stop-opacity="0"/><stop offset="1" stop-color="#000" stop-opacity=".35"/>'
           f'</linearGradient></defs>{body}</svg>')
    png = cairosvg.svg2png(svg.encode(), output_width=int(w * CELL), output_height=int(h * CELL))
    target = OUT / f'{name}.png'
    target.parent.mkdir(parents=True, exist_ok=True)
    Image.open(io.BytesIO(png)).convert('RGBA').save(target, optimize=True)


# ── Props ──

WALNUT, OAK, MAHOGANY = '#5a3a24', '#80592f', '#4c2219'
BRASS, STEEL, PAPER, IVORY = '#b8923f', '#7d8186', '#e6dcc2', '#ece4d0'


def cushion(x, y, w, h, c):
    return box(x, y, w, h, c, 0.09) + gloss(x, y, w, h, 0.09, 0.12)


def sofa(name, c, arms):
    save(name, 2, 1, box(.06, .06, 1.88, .82, arms, .14) + cushion(.24, .3, .74, .52, c) + cushion(1.02, .3, .74, .52, c)
         + box(.2, .1, 1.6, .2, arms, .09) + ''.join(disc(.36 + i * .32, .2, .018, BRASS, sw=.005) for i in range(5)))


def armchair(name, c, arms):
    save(name, 1, 1, box(.12, .1, .76, .78, arms, .14) + cushion(.26, .32, .48, .5, c) + box(.22, .13, .56, .19, arms, .08))


def desk(name, typewriter):
    b = disc(1.0, .8, .16, '#5b2a22') + box(.08, .06, 1.84, .62, WALNUT) + gloss(.08, .06, 1.84, .62)
    b += box(.62, .16, .76, .42, '#2f4a3a', .02, sw=.015)
    if typewriter:
        b += box(.78, .2, .44, .32, '#25272b', .05) + box(.86, .14, .28, .12, PAPER, .01, sw=.01)
        b += ''.join(disc(.86 + i * .07, .38 + j * .06, .02, IVORY, sw=.004) for i in range(5) for j in range(2))
    else:
        b += box(.76, .2, .24, .32, PAPER, .01, sw=.01, extra='transform="rotate(-9 .88 .36)"') + box(1.04, .22, .22, .3, PAPER, .01, sw=.01)
        b += ''.join(line(1.08, .28 + i * .05, 1.22, .28 + i * .05, '#6b6254', .01) for i in range(4))
    b += disc(1.68, .24, .1, '#2f6b4a') + disc(1.68, .24, .04, '#ffe9b0', sw=0)
    b += box(.2, .22, .22, .3, '#7a2b26', .02) + box(.24, .19, .22, .3, '#2c4461', .02)
    save(name, 2, 1, b)


def bed(name, blanket):
    b = box(.08, .03, .84, .12, '#3b3d41', .05) + box(.1, .1, .8, 1.82, IVORY, .06) + box(.18, .17, .64, .34, '#faf6ea', .1, sw=.015)
    b += box(.1, .62, .8, 1.28, blanket, .07) + gloss(.1, .62, .8, 1.28, .07) + box(.1, .6, .8, .17, IVORY, .04, sw=.015)
    b += box(.08, 1.86, .84, .09, '#3b3d41', .04)
    save(name, 1, 2, b)


def bookshelf(name, seed):
    r = random.Random(seed)
    b, x = box(.04, .04, 1.92, .46, MAHOGANY, .02), .1
    while x < 1.84:
        w = r.uniform(.05, .1)
        b += box(x, .1 + r.uniform(0, .05), w, .3, r.choice(['#6e2a26', '#2b3f57', '#3c5236', '#8b6a35', '#4a3350', '#2a2623']), .008, sw=.01)
        x += w + .006
    save(name, 2, 1, b)


def car(name, body):
    b = ''.join(box(x, y, .2, .62, '#17181a', .08) for x in (.1, 1.7) for y in (.42, 2.86))
    b += path('M.3 .55 Q.3 .16 1 .14 Q1.7 .16 1.7 .55 L1.76 3.5 Q1.7 3.86 1 3.88 Q.3 3.86 .24 3.5 Z', body, sw=.035)
    b += path('M.24 .5 Q.14 .8 .22 1.22 M1.76 .5 Q1.86 .8 1.78 1.22', stroke=body, sw=.12)
    b += path('M.56 .24 L.6 1.24 M1.44 .24 L1.4 1.24', stroke='#ffffff', sw=.015, extra='opacity=".35"')
    b += box(.4, 1.3, 1.2, .3, '#8fa9b0', .06) + box(.38, 1.62, 1.24, 1.55, '#2a2521', .1) + gloss(.38, 1.62, 1.24, 1.55, .1, .2)
    b += box(.5, 3.2, 1.0, .2, '#73898f', .05)
    b += ''.join(disc(x, .2, .12, '#f7edc4') for x in (.42, 1.58)) + box(.72, .1, .56, .1, STEEL, .03)
    b += disc(1, 3.72, .22, '#1c1c1e') + disc(1, 3.72, .1, STEEL)
    save(name, 2, 4, b)


def props():
    sofa('props/sofa-1', '#6f3a35', '#54251f')
    sofa('props/sofa-2', '#47603f', '#31452c')
    armchair('props/armchair-1', '#6f3a35', '#54251f')
    armchair('props/armchair-2', '#8a6a3f', '#614626')
    desk('props/desk-1', True)
    desk('props/desk-2', False)
    bed('props/bed-1', '#5b6b57')
    bed('props/bed-2', '#6b3f3a')
    bookshelf('props/bookshelf-1', 3)
    bookshelf('props/bookshelf-2', 8)
    car('props/car-1', '#23262b')
    car('props/car-2', '#4a2326')

    chairs = ''.join(box(x, y, .34, .3, '#5b2a22', .07) for x, y in ((.33, .06), (1.33, .06), (.33, 1.64), (1.33, 1.64)))
    save('props/table', 2, 2, chairs + box(.18, .32, 1.64, 1.36, WALNUT, .06) + gloss(.18, .32, 1.64, 1.36)
         + box(.75, .32, .5, 1.36, '#d9cda9', .0, sw=.012) + disc(1, 1, .13, '#8aa3a0') + disc(1, 1, .07, '#a83a3a', sw=.01)
         + ''.join(disc(x, y, .13, IVORY, sw=.012) for x, y in ((.5, .6), (1.5, .6), (.5, 1.4), (1.5, 1.4))))
    save('props/card-table', 2, 2, ''.join(disc(1 + .78 * math.cos(a), 1 + .78 * math.sin(a), .17, '#5b2a22') for a in (.8, 2.35, 3.9, 5.5))
         + disc(1, 1, .66, WALNUT) + f'<circle cx="1" cy="1" r=".6" fill="#2d5140"/>'
         + ''.join(box(.72 + i * .17, .9 + (i % 2) * .1, .11, .16, IVORY, .01, sw=.008, extra=f'transform="rotate({i * 13 - 20} {.77 + i * .17} 1)"') for i in range(4))
         + disc(1.3, .7, .06, '#a83a3a', sw=.01) + disc(1.36, .78, .06, '#d6c06a', sw=.01) + disc(.7, 1.32, .08, '#b06a2c', sw=.012))
    save('props/bar', 4, 1, box(.06, .12, 3.88, .66, MAHOGANY) + gloss(.06, .12, 3.88, .66) + box(.06, .66, 3.88, .14, '#7a4a2c', .03)
         + ''.join(disc(.4 + i * .3, .32, .06, c, sw=.012) + disc(.4 + i * .3, .32, .025, '#d8cba6', sw=0) for i, c in enumerate(('#3d5a3a', '#7a4a1e', '#3d5a3a', '#20262c', '#8a5a24')))
         + ''.join(disc(x, .56, .05, '#b9c7c6', sw=.01) for x in (2.2, 2.4, 3.1)) + box(3.3, .2, .42, .34, BRASS, .04) + box(3.36, .4, .3, .1, IVORY, .01, sw=.01))
    save('props/gramophone', 1, 1, '<g transform="translate(0 .11)">' + box(.2, .3, .6, .56, MAHOGANY) + gloss(.2, .3, .6, .56) + disc(.5, .6, .2, '#17161a')
         + disc(.5, .6, .07, '#8e2f2a', sw=.01) + path('M.5 .3 Q.2 .32 .1 .06 Q.4 -.02 .62 .1 Q.62 .24 .5 .3 Z', BRASS)
         + path('M.48 .27 Q.28 .24 .2 .1', stroke='#e9cf87', sw=.02) + line(.7, .4, .56, .52, STEEL, .03) + '</g>')
    keys = ''.join(line(.16 + i * .07, .6, .16 + i * .07, .78, '#8a8272', .006) for i in range(25))
    keys += ''.join(box(.18 + i * .07, .6, .035, .1, '#151515', 0, sw=0) for i in range(24) if i % 7 not in (2, 6))
    save('props/piano', 2, 1, box(.76, .8, .48, .17, '#5b2a22', .04) + box(.04, .05, 1.92, .55, '#1f1512') + gloss(.04, .05, 1.92, .55)
         + box(.1, .58, 1.8, .21, IVORY, .01, sw=.015) + keys + box(.78, .3, .44, .22, PAPER, .01, sw=.01))
    save('props/fireplace', 2, 1, box(.04, .02, 1.92, .6, '#7f7a74', .02) + box(.04, .02, 1.92, .18, '#a39d95', .02)
         + box(.42, .22, 1.16, .5, '#15100e', .03) + box(.2, .72, 1.6, .14, '#5d5954', .02) + glow(1, .48, .42, '#ff7a22', .6)
         + path('M.72 .62 Q.76 .36 .9 .44 Q1 .24 1.1 .42 Q1.26 .34 1.28 .62 Z', '#f0762a', sw=0) + path('M.86 .62 Q.94 .4 1.02 .48 Q1.12 .44 1.14 .62 Z', '#ffd25e', sw=0)
         + line(.7, .64, 1.3, .6, '#3d2414', .07))
    save('props/stove', 1, 1, box(.1, .06, .8, .74, '#2b2d30') + ''.join(disc(x, y, .13, '#44474c') + disc(x, y, .06, '#1a1a1c')
         for x, y in ((.32, .26), (.68, .26), (.32, .58), (.68, .58))) + box(.16, .8, .68, .06, STEEL, .02))
    save('props/icebox', 1, 1, box(.12, .06, .76, .7, '#b99a68') + gloss(.12, .06, .76, .7) + box(.12, .66, .76, .12, '#8d7145', .02) + box(.44, .7, .14, .05, BRASS, .01))
    save('props/sink', 1, 1, box(.14, .04, .72, .6, IVORY, .08) + box(.23, .16, .54, .4, '#c4c5bd', .1, sw=.015) + disc(.5, .36, .035, '#3b3b3b')
         + line(.5, .06, .5, .22, STEEL, .06) + disc(.34, .1, .035, STEEL) + disc(.66, .1, .035, STEEL))
    save('props/bathtub', 1, 2, box(.1, .06, .8, 1.86, IVORY, .38) + box(.2, .17, .6, 1.64, '#a9bfc0', .29, sw=.02)
         + path('M.3 .6 Q.4 .5 .5 .6 T.7 .6 M.3 1.1 Q.4 1 .5 1.1 T.7 1.1', stroke='#d3e2e2', sw=.02) + line(.5, .08, .5, .24, BRASS, .06))
    save('props/toilet', 1, 1, box(.24, .04, .52, .24, WALNUT, .04) + f'<ellipse cx=".5" cy=".56" rx=".22" ry=".3" fill="{IVORY}" stroke="{INK}" stroke-width=".025"/>'
         + '<ellipse cx=".5" cy=".57" rx=".12" ry=".18" fill="#9fb0ae"/>')
    save('props/filing-cabinet-1', 1, 1, box(.18, .05, .64, .66, '#5c6a58') + gloss(.18, .05, .64, .66) + box(.18, .66, .64, .12, '#475344', .02) + box(.42, .7, .16, .04, BRASS, .01))
    save('props/filing-cabinet-2', 1, 1, box(.18, .05, .64, .66, OAK) + gloss(.18, .05, .64, .66) + box(.2, .66, .6, .28, PAPER, .01, sw=.015)
         + ''.join(line(.26 + i * .08, .68, .26 + i * .08, .9, '#a8997a', .02) for i in range(7)) + box(.42, .92, .16, .04, BRASS, .01))
    save('props/safe', 1, 1, box(.12, .06, .76, .74, '#34383d', .06, sw=.035) + box(.2, .14, .6, .52, '#454b52', .03) + disc(.5, .8, .09, BRASS)
         + ''.join(line(.5, .8, .5 + .14 * math.cos(a), .8 + .14 * math.sin(a), BRASS, .025) for a in (0, 2.1, 4.2)))
    save('props/clock', 1, 1, box(.24, .04, .52, .36, MAHOGANY, .03) + gloss(.24, .04, .52, .36) + box(.3, .36, .4, .07, '#6f3a27', .02) + disc(.5, .4, .06, BRASS))
    save('props/telephone', 1, 1, disc(.5, .5, .34, WALNUT) + gloss(.16, .16, .68, .68, .34) + disc(.5, .52, .15, '#1b1b1d') + disc(.5, .52, .07, STEEL, sw=.01)
         + path('M.26 .34 Q.5 .2 .74 .34', stroke='#1b1b1d', sw=.09))
    save('props/floor-lamp', 1, 1, glow(.5, .5, .48, '#ffdf9a', .5) + disc(.5, .5, .25, '#d8b878') + ''.join(
        line(.5 + .1 * math.cos(a), .5 + .1 * math.sin(a), .5 + .24 * math.cos(a), .5 + .24 * math.sin(a), '#9b7a42', .014) for a in np.arange(0, 6.28, .52))
         + disc(.5, .5, .08, '#fff3cf', sw=.01))
    save('props/wall-lamp', 1, 1, glow(.5, .22, .34, '#ffd68a', .55) + box(.42, .02, .16, .1, BRASS, .02) + disc(.5, .2, .1, '#fff0c4', stroke='#8b6d33'))
    save('props/oil-lantern', 1, 1, glow(.5, .5, .44, '#ffb95e', .5) + disc(.5, .5, .17, '#6a5a3a') + disc(.5, .5, .1, '#ffe3a0', sw=.01)
         + path('M.3 .5 Q.5 .2 .7 .5', stroke='#3a3226', sw=.025))
    save('props/streetlamp', 1, 1, glow(.5, .5, .48, '#ffe2a6', .45) + disc(.5, .5, .2, '#22282a') + ''.join(
        line(.5, .5, .5 + .2 * math.cos(a), .5 + .2 * math.sin(a), '#0f1213', .03) for a in (.78, 2.35, 3.92, 5.5)) + disc(.5, .5, .1, '#fff1cb', sw=.01))
    for i, (field, edge) in enumerate((('#6b2b2a', '#26324a'), ('#2f4152', '#6b2b2a')), 1):
        b = box(.08, .08, 2.84, 1.84, edge, .02) + ''.join(line(.02, .1 + k * .06, .08, .1 + k * .06, IVORY, .02) + line(2.92, .1 + k * .06, 2.98, .1 + k * .06, IVORY, .02) for k in range(31))
        b += box(.2, .2, 2.6, 1.6, '#c2a468', .0, sw=0) + box(.25, .25, 2.5, 1.5, field, .0, sw=0)
        b += path('M1.5 .42 L2.3 1 L1.5 1.58 L.7 1 Z', '#c2a468', sw=0) + path('M1.5 .54 L2.12 1 L1.5 1.46 L.88 1 Z', edge, sw=0)
        b += ''.join(disc(1.5 + .32 * math.cos(a), 1 + .22 * math.sin(a), .06, '#c2a468', sw=0) for a in np.arange(0, 6.28, .785)) + disc(1.5, 1, .1, field, sw=0)
        b += ''.join(disc(x, y, .1, '#c2a468', sw=0) + disc(x, y, .05, edge, sw=0) for x in (.5, 2.5) for y in (.48, 1.52))
        save(f'props/rug-{i}', 3, 2, b)
    a7 = [2 * math.pi * k * 3 / 7 - math.pi / 2 for k in range(7)]
    star = 'M' + ' L'.join(f'{1.5 + 1.12 * math.cos(a):.3f} {1.5 + 1.12 * math.sin(a):.3f}' for a in a7) + ' Z'
    chalk = '#d9d3c4'
    b = ''.join(f'<circle cx="1.5" cy="1.5" r="{r}" fill="none" stroke="{chalk}" stroke-width="{w}" opacity=".85"/>' for r, w in ((1.36, .035), (1.14, .025), (.36, .025)))
    b += path(star, stroke=chalk, sw=.03, extra='opacity=".85"') + path('M1.32 1.5 Q1.5 1.34 1.68 1.5 Q1.5 1.66 1.32 1.5 Z', stroke=chalk, sw=.025) + disc(1.5, 1.5, .05, chalk, sw=0)
    r = random.Random(5)
    for k in range(18):
        a = 2 * math.pi * k / 18
        pts = ' L'.join(f'{r.uniform(-.06, .06):.3f} {r.uniform(-.07, .07):.3f}' for _ in range(3))
        b += f'<g transform="translate({1.5 + 1.25 * math.cos(a)} {1.5 + 1.25 * math.sin(a)}) rotate({math.degrees(a) + 90})">{path("M" + pts, stroke=chalk, sw=.02)}</g>'
    b += ''.join(disc(x, y, r_, '#5e1512', sw=0, extra='opacity=".7"') for x, y, r_ in ((1.9, 1.75, .09), (2.02, 1.86, .05), (1.82, 1.92, .035), (1.1, 1.2, .05)))
    for a in a7:
        b += glow(1.5 + 1.2 * math.cos(a), 1.5 + 1.2 * math.sin(a), .17, '#ffb75e', .5) + disc(1.5 + 1.2 * math.cos(a), 1.5 + 1.2 * math.sin(a), .05, '#fff0c8', sw=.01)
    save('props/ritual-circle', 3, 3, b)


# ── Walls: one cell centred on the grid line, lying horizontally ──

def walls():
    dark, plaster, light = '#191412', '#8a7c66', '#b3a486'
    t = .1

    def arms(*names):
        rects = {'right': (.5, .5 - t, .5, 2 * t), 'left': (0, .5 - t, .5, 2 * t), 'down': (.5 - t, .5, 2 * t, .5), 'up': (.5 - t, 0, 2 * t, .5)}
        out = ''
        for grow, color in ((.03, dark), (0, plaster), (-.05, light)):
            c = t + grow
            out += f'<rect x="{.5 - c}" y="{.5 - c}" width="{2 * c}" height="{2 * c}" fill="{color}"/>'
            for n in names:
                x, y, w, h = rects[n]
                x, y, w, h = (x, y - grow, w, h + 2 * grow) if n in ('left', 'right') else (x - grow, y, w + 2 * grow, h)
                out += f'<rect x="{x}" y="{y}" width="{w}" height="{h}" fill="{color}"/>'
        return out

    def joint(*names):
        # Only the centre: the straight pieces already draw the rest of each arm.
        return f'<svg x="0" y="0" width="1" height="1" viewBox="0 0 1 1"><clipPath id="c"><rect x=".3" y=".3" width=".4" height=".4"/></clipPath><g clip-path="url(#c)">{arms(*names)}</g></svg>'

    save('walls/straight', 1, 1, arms('left', 'right'))
    save('walls/end', 1, 1, joint('right'))
    save('walls/corner', 1, 1, joint('right', 'down'))
    save('walls/tee', 1, 1, joint('right', 'down', 'left'))
    save('walls/cross', 1, 1, joint('right', 'down', 'left', 'up'))
    frame = f'<rect x="0" y="{.5 - .12}" width="1" height=".24" fill="{dark}"/>'
    posts = ''.join(f'<rect x="{x}" y="{.5 - .1}" width=".1" height=".2" fill="{plaster}"/>' for x in (.02, .88))
    save('walls/window', 1, 1, frame + posts + '<rect x=".13" y=".45" width=".74" height=".1" fill="#93aeb4"/>'
         + ''.join(f'<rect x="{x}" y=".44" width=".025" height=".12" fill="#e9e2d0"/>' for x in (.36, .61)) + '<rect x=".15" y=".46" width=".7" height=".025" fill="#d7e6e8"/>')
    leaf = '<rect x=".12" y=".43" width=".76" height=".14" rx=".02" fill="#6e3f26"/><rect x=".16" y=".455" width=".68" height=".03" fill="#93603c"/>'
    save('walls/door', 1, 1, frame + posts + leaf + disc(.78, .52, .03, BRASS, sw=.008))
    save('walls/locked_door', 1, 1, frame + posts + leaf + disc(.78, .52, .03, BRASS, sw=.008) + box(.45, .44, .1, .12, STEEL, .01, sw=.01))


# ── Seamless floor textures ──

def noise(n, octaves, seed):
    """Tileable value noise between -1 and 1."""
    r = np.random.default_rng(seed)
    total = np.zeros((n, n))
    for cells, weight in octaves:
        grid = r.uniform(-1, 1, (cells, cells))
        t = np.arange(n) / n * cells
        i = t.astype(int)
        f = t - i
        f = f * f * (3 - 2 * f)
        j = (i + 1) % cells
        top = grid[i][:, i] * (1 - f) + grid[i][:, j] * f
        low = grid[j][:, i] * (1 - f) + grid[j][:, j] * f
        total += weight * (top * (1 - f)[:, None] + low * f[:, None])
    return total


def texture(name, rgb, shade):
    px = np.clip(np.asarray(rgb, float) * (1 + shade[..., None]), 0, 255).astype('uint8')
    target = OUT / f'floors/{name}.jpg'
    target.parent.mkdir(parents=True, exist_ok=True)
    Image.fromarray(px).save(target, quality=86)


def floors():
    n = 480  # four cells
    y, x = np.mgrid[0:n, 0:n]
    r = np.random.default_rng(11)
    fine = r.uniform(-1, 1, (n, n)) * .035

    # Parquet: blocks of five strips, turned alternately.
    b, strips = n // 8, 5
    bx, by = x // b, y // b
    turned = (bx + by) % 2 == 1
    along, across = np.where(turned, y % b, x % b), np.where(turned, x % b, y % b)
    strip = across * strips // b
    tone = r.uniform(-.13, .13, (8, 8, strips))[by, bx, strip]
    gap = (across % (b // strips) == 0) | (along == 0)
    grain = np.sin(across * 1.9 + r.uniform(0, 6, (8, 8, strips))[by, bx, strip] + along * .05) * .03
    texture('parquet', (112, 72, 42), tone + grain + fine - gap * .45 + noise(n, [(4, .05)], 1))

    # Kitchen and bathroom tiles, two per cell.
    c = n // 8
    white = (x // c + y // c) % 2 == 0
    base = np.where(white[..., None], (196, 189, 170), (62, 66, 66))
    joint = (x % c < 2) | (y % c < 2)
    texture('tiles', base, fine + noise(n, [(4, .07), (16, .05)], 2) - joint * .35)

    texture('carpet', (92, 38, 38), r.uniform(-1, 1, (n, n)) * .1 + noise(n, [(4, .05)], 3)
            + (((x % 120 - 60) ** 2 + (y % 120 - 60) ** 2 < 150) * .35) + ((abs(x % 120 - 60) + abs(y % 120 - 60) == 40) * .3))
    texture('concrete', (112, 110, 104), fine * 1.4 + noise(n, [(4, .12), (12, .08), (40, .05)], 4)
            - ((x % 240 < 2) | (y % 240 < 2)) * .3)
    texture('asphalt', (62, 63, 66), r.uniform(-1, 1, (n, n)) * .13 + noise(n, [(3, .1), (10, .08)], 5))

    # Cobbles: rows of rounded stones, every other row shifted.
    h, w = n // 16, n // 12
    row = y // h
    xs = (x + (row % 2) * (w // 2)) % n
    dx, dy = (xs % w - w / 2) / (w / 2), (y % h - h / 2) / (h / 2)
    dome = 1 - (abs(dx) ** 3 + abs(dy) ** 3)
    tone = r.uniform(-.16, .16, (16, 12))[row, xs // w]
    texture('cobbles', (104, 101, 98), np.where(dome > .12, tone + dome * .18 - dy * .1, -.55) + fine)


if __name__ == '__main__':
    props()
    walls()
    floors()
    files = [f for f in OUT.rglob('*') if f.suffix in ('.png', '.jpg')]
    print(f'{len(files)} images, {sum(f.stat().st_size for f in files) // 1024} KB')
