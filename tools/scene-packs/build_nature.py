#!/usr/bin/env python3
"""Builds trees, bushes, rocks and pillars and renders them from above. Needs: pip install bpy pillow numpy

    python3 build_nature.py output_dir [name...]

Replaces the low-poly ones where floors are semi-realistic. Same camera, scale and light as render_models.py.
"""
import math
import pathlib
import sys

import bpy
import numpy as np

import render_models


def material(name, roughness=.75):
    m = bpy.data.materials.get(name)
    if m:
        return m
    m = bpy.data.materials.new(name)
    m.use_nodes = True
    shader = m.node_tree.nodes['Principled BSDF']
    shader.inputs['Roughness'].default_value = roughness
    shader.inputs['Specular IOR Level'].default_value = .2
    color = m.node_tree.nodes.new('ShaderNodeVertexColor')
    color.layer_name = 'color'
    m.node_tree.links.new(color.outputs['Color'], shader.inputs['Base Color'])
    return m


def mesh(name, vertices, faces, colors):
    """colors: one sRGB value per vertex, 0 to 1."""
    data = bpy.data.meshes.new(name)
    data.from_pydata(vertices.tolist(), [], faces.tolist())
    linear = np.where(colors <= .04045, colors / 12.92, ((np.clip(colors, 0, 1) + .055) / 1.055) ** 2.4)
    layer = data.color_attributes.new('color', 'FLOAT_COLOR', 'POINT')
    layer.data.foreach_set('color', np.column_stack([linear, np.ones(len(linear))]).ravel().astype('f'))
    data.materials.append(material(name))
    o = bpy.data.objects.new(name, data)
    bpy.context.scene.collection.objects.link(o)
    return o


def rgb(code):
    return np.array([int(code[i:i + 2], 16) for i in (1, 3, 5)]) / 255


def unit(v):
    return v / np.maximum(np.linalg.norm(v, axis=-1, keepdims=True), 1e-9)


def blades(centers, along, normal, length, width, colors):
    """One pointed leaf (four corners) at each centre."""
    side = unit(np.cross(normal, along)) * width[:, None]
    tip = along * length[:, None]
    corners = np.stack([centers - tip * .5, centers + side * .5, centers + tip * .5, centers - side * .5], 1)
    n = len(centers)
    return mesh('leaf', corners.reshape(-1, 3), np.arange(n * 4).reshape(n, 4), np.repeat(colors, 4, 0))


def foliage(r, clumps, dark, pale, count, size):
    """Leaves on the surface of overlapping balls: (x, y, z, radius)."""
    clumps = np.array(clumps)
    share = clumps[:, 3] ** 2 / (clumps[:, 3] ** 2).sum()
    which = r.choice(len(clumps), count, p=share)
    out = unit(r.normal(size=(count, 3)))
    out[:, 2] = np.where(out[:, 2] < -.2, -out[:, 2], out[:, 2])
    radius = clumps[which, 3] * r.uniform(.72, 1.1, count) * (1 + .12 * np.sin(out[:, 0] * 9 + which) * np.sin(out[:, 1] * 8 + which * 2))
    centers = clumps[which, :3] + out * radius[:, None]
    normal = unit(out + r.normal(0, .45, (count, 3)) + [0, 0, .35])
    along = unit(np.cross(normal, r.normal(size=(count, 3))))
    tone = np.clip(.5 + (radius / clumps[which, 3] - .92) * 1.8 + r.normal(0, .2, count) + (which % 5 - 2) * .06, 0, 1)[:, None]
    colors = rgb(dark) * (1 - tone) + rgb(pale) * tone
    blades(centers, along, normal, size * r.uniform(.7, 1.3, count), size * .62 * r.uniform(.8, 1.2, count), colors)
    # A dark heart, so that the ground does not show between the leaves.
    for x, y, z, radius in clumps:
        bpy.ops.mesh.primitive_uv_sphere_add(segments=20, ring_count=12, radius=radius * .8, location=(x, y, z))
        ball = bpy.context.object
        ball.data.materials.append(plain('heart', rgb(dark) * .45))


def plain(name, color):
    m = bpy.data.materials.get(name) or bpy.data.materials.new(name)
    m.use_nodes = True
    m.node_tree.nodes['Principled BSDF'].inputs['Base Color'].default_value = (*(np.array(color) ** 2.2), 1)
    m.node_tree.nodes['Principled BSDF'].inputs['Roughness'].default_value = 1
    return m


def tree(seed, dark, pale, spread=.6, clumps=13):
    r = np.random.default_rng(seed)
    balls = [(0, 0, 1.25, .42)]
    for i in range(clumps):
        a = i * 2.39996 + r.uniform(-.3, .3)
        d = spread * math.sqrt((i + .8) / clumps) * r.uniform(.88, 1.06)
        balls.append((math.cos(a) * d, math.sin(a) * d, 1.15 - d * .75 + r.uniform(-.08, .12), r.uniform(.24, .36)))
    foliage(r, balls, dark, pale, 15000, .062)


def pine(seed, dark, pale):
    r = np.random.default_rng(seed)
    centers, along, colors = [], [], []
    for level in range(9):
        reach, z = .93 * (1 - level / 9) ** .85, .3 + level * .24
        count = max(5, int(17 * reach + 3))
        for k in range(count):
            a = 2 * math.pi * (k + r.uniform(-.25, .25)) / count + level * .7
            length = reach * r.uniform(.82, 1.05)
            ahead, aside = np.array([math.cos(a), math.sin(a), -.32]), np.array([-math.sin(a), math.cos(a), 0])
            n = int(300 * length) + 40
            t = r.uniform(.05, 1, n)
            way = r.choice([-1, 1], n)
            # Twigs get shorter towards the tip of the branch.
            off = r.uniform(0, 1, n) * .17 * (1.08 - t) * way * (.4 + length)
            centers.append(np.array([0, 0, z]) + ahead * (t * length)[:, None] + aside * off[:, None] + [0, 0, 1] * r.uniform(0, .04, n)[:, None])
            along.append(unit(ahead + aside * (way * r.uniform(.5, 1.1, n))[:, None]))
            tone = np.clip(t * .55 + r.normal(.12, .14, n) + level * .03, 0, 1)[:, None]
            colors.append(rgb(dark) * (1 - tone) + rgb(pale) * tone)
    centers, along, colors = np.concatenate(centers), np.concatenate(along), np.concatenate(colors)
    n = len(centers)
    blades(centers, along, unit(r.normal(0, .3, (n, 3)) + [0, 0, 1]), r.uniform(.05, .09, n), r.uniform(.012, .02, n), colors)
    bpy.ops.mesh.primitive_cone_add(vertices=24, radius1=.62, radius2=.02, depth=1.9, location=(0, 0, 1.05))
    bpy.context.object.data.materials.append(plain('heart', rgb(dark) * .5))


def bush(seed, dark, pale):
    r = np.random.default_rng(seed)
    balls = [(0, 0, .16, .24)]
    for i in range(6):
        a, d = i * 2.4 + r.uniform(-.4, .4), r.uniform(.13, .22)
        balls.append((math.cos(a) * d, math.sin(a) * d, .1 + r.uniform(0, .06), r.uniform(.13, .19)))
    foliage(r, balls, dark, pale, 3200, .055)


def rocks(seed, stones):
    """Each stone (x, y, radius) is a ball cut by random planes, with rough faces."""
    from mathutils import Vector, noise
    r = np.random.default_rng(seed)
    for x, y, size in stones:
        bpy.ops.mesh.primitive_ico_sphere_add(subdivisions=6, radius=1)
        ball = bpy.context.object
        way = np.empty(len(ball.data.vertices) * 3)
        ball.data.vertices.foreach_get('co', way)
        way = unit(way.reshape(-1, 3))
        faces = np.array([f.vertices[:] for f in ball.data.polygons])
        bpy.data.objects.remove(ball, do_unlink=True)
        planes = unit(r.normal(size=(17, 3)) * [1, 1, .8])
        reach = r.uniform(.66, .95, 17) / np.maximum(way @ planes.T, .05)
        radius = np.minimum(reach.min(1), 1.02)
        shift = r.uniform(0, 50, 3)
        rough = np.array([noise.fractal(Vector(d * 2.4 + shift), 1, 2, 6) for d in way])
        spots = np.array([noise.fractal(Vector(d * 1.1 + shift[::-1]), 1, 2, 3) for d in way])
        points = way * (radius + rough * .035)[:, None] * size * [1, r.uniform(.72, .95), .62] + [x, y, size * .3]
        tone = np.clip(.5 + rough * .5 + spots * .35, 0, 1)[:, None]
        colors = rgb('#5b5751') * (1 - tone) + rgb('#99938a') * tone
        moss = np.clip(spots * 1.7 - .45, 0, .55)[:, None] * (way[:, 2:3] > .1)
        mesh('rock', points, faces, colors * (1 - moss) + rgb('#5c6639') * moss)


def pillar(seed):
    """A round shaft on a square base, turned from its profile. Pale, because it is cover and has to be seen."""
    from mathutils import Vector, noise
    r = np.random.default_rng(seed)
    # (radius, height, how square it is)
    profile = [(.45, 0, 1), (.45, .16, 1), (.43, .19, 1), (.41, .19, 0), (.41, .25, 0), (.36, .31, 0),
               (.315, .34, 0), (.315, 1.1, 0), (.295, 1.14, 0), (0, 1.14, 0)]
    rings, around = [], 256
    a = np.arange(around) * 2 * math.pi / around
    way = np.column_stack([np.cos(a), np.sin(a)])
    square = way / np.abs(way).max(1)[:, None]
    for (r1, z1, q1), (r2, z2, q2) in zip(profile, profile[1:]):
        for t in np.linspace(0, 1, 14, endpoint=False):
            radius, z, q = r1 + (r2 - r1) * t, z1 + (z2 - z1) * t, q1 if q1 == q2 else round(t)
            rings.append(np.column_stack([(square if q else way) * radius, np.full(around, z)]))
    rings.append(np.column_stack([way * 0, np.full(around, profile[-1][1])]))
    points = np.concatenate(rings)
    shift = Vector(r.uniform(0, 50, 3))
    rough = np.array([noise.fractal(Vector(p * 7) + shift, 1, 2, 5) for p in points])
    points = points + np.column_stack([rough * .006, rough[::-1] * .006, rough * .012])
    tone = np.clip(.5 + rough * .55, 0, 1)[:, None]
    n = len(rings)
    i, j = np.meshgrid(np.arange(n - 1), np.arange(around), indexing='ij')
    k = (j + 1) % around
    faces = np.stack([i * around + j, i * around + k, (i + 1) * around + k, (i + 1) * around + j], -1).reshape(-1, 4)
    mesh('rock', points, faces, rgb('#8f887b') * (1 - tone) + rgb('#d2cabb') * tone)


# name: (cells across, how to build it)
NATURE = {
    'tree-1': (2, lambda: tree(1, '#35491f', '#8ba650')),
    'tree-2': (2, lambda: tree(2, '#3b4d22', '#9cae58', .62, 16)),
    'tree-3': (2, lambda: pine(3, '#2a3f26', '#759460')),
    'autumn_tree-1': (2, lambda: tree(4, '#6b3417', '#c4803a')),
    'autumn_tree-2': (2, lambda: tree(5, '#775022', '#c9a24a', .62, 15)),
    'bush-1': (1, lambda: bush(6, '#384d22', '#93ab58')),
    'bush-2': (1, lambda: bush(7, '#415425', '#a3b362')),
    'rock-1': (1, lambda: rocks(8, [(0, 0, .4)])),
    'rock-2': (1, lambda: rocks(9, [(-.05, .04, .38)])),
    'rock-3': (1, lambda: rocks(10, [(-.1, .08, .3), (.2, -.17, .19)])),
    'rock-4': (1, lambda: rocks(11, [(.09, .09, .29), (-.2, -.1, .2), (.13, -.25, .13)])),
    'pillar': (1, lambda: pillar(13)),
    'rock-5': (1, lambda: rocks(12, [(0, 0, .36), (.3, -.25, .1)])),
}


def main(output, *only):
    output = pathlib.Path(output).resolve()
    output.mkdir(parents=True, exist_ok=True)
    scene = render_models.setup()
    scene.render.resolution_percentage = 100
    keep = set(bpy.data.objects)
    for name, (size, build) in NATURE.items():
        if only and not any(name.startswith(o) for o in only):
            continue
        build()
        scene.camera.data.ortho_scale = size
        scene.render.resolution_x = scene.render.resolution_y = size * render_models.CELL
        scene.render.filepath = str(output / f'{name}.png')
        bpy.ops.render.render(write_still=True)
        render_models.finish(output / f'{name}.png', {})
        for o in [o for o in bpy.data.objects if o not in keep]:
            bpy.data.objects.remove(o, do_unlink=True)


if __name__ == '__main__':
    main(*sys.argv[1:])
