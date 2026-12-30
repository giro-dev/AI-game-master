#!/usr/bin/env python3
"""Renders 3D models from above as scene pack props. Needs: pip install bpy pillow numpy

    python3 render_models.py catalogue.json models_dir output_dir

The catalogue maps each output image to one model or several:

    {
      "barrel-1": {"size": [1, 1], "models": ["barrel_large"]},
      "table-1":  {"size": [2, 2], "models": [
          {"file": "table"},
          {"file": "chair", "at": [0, 1.2], "turn": 180}]}
    }

size   cells of the prop, [along its back, back to front]; the models are scaled to fit
at     offset in model units, [right, towards the front]
up     height in model units, to put things on a table
scale  size relative to the other models; packs do not share a scale
turn   degrees anticlockwise seen from above, for models whose back is not at the top
tilt   degrees to lay down something modelled standing, around its left-right axis
fill   share of the cells the prop takes, 0.9 by default
align  "back" puts it against the top edge, for things that stand against a wall
recolor  {"blue": "#7a2f2f"} changes every shade of one hue: red, orange, yellow, green, cyan, blue, purple,
         or wood

cut    polygons, with corners from 0 to 1, that keep the object and drop the floor tile it comes with
floor  "shadow" leaves the shadows that fall on that tile

"_all" holds a recolor for every prop.

Models are named without extension. "Halloween:bench" picks the one in a folder with that word when
several packs use the same name. A key starting with "_" is a comment.
"""
import json
import math
import pathlib
import sys

import bpy
import numpy as np
from PIL import Image, ImageDraw
from mathutils import Matrix, Vector

CELL = 160
WALL = 0.1  # the part of a cell that half a wall covers
HUES = {'red': (345, 12), 'orange': (12, 38), 'yellow': (38, 65), 'green': (65, 160), 'cyan': (160, 190),
        'blue': (190, 250), 'purple': (250, 345)}
# Wood is a dull red-orange: told apart from food and cloth by its saturation (0-255).
WOOD = ((3, 24), (55, 150))


def setup():
    bpy.ops.wm.read_factory_settings(use_empty=True)
    scene = bpy.context.scene
    scene.render.engine = 'CYCLES'
    scene.cycles.samples = 48
    scene.cycles.use_denoising = True
    scene.render.film_transparent = True
    scene.render.image_settings.file_format = 'PNG'
    scene.render.image_settings.color_mode = 'RGBA'
    scene.view_settings.view_transform = 'Standard'

    # Same light for every prop: soft sky and a sun from the top left of the map.
    world = bpy.data.worlds.new('sky')
    world.use_nodes = True
    world.node_tree.nodes['Background'].inputs[0].default_value = (0.92, 0.95, 1, 1)
    world.node_tree.nodes['Background'].inputs[1].default_value = 0.55
    scene.world = world
    sun = bpy.data.objects.new('sun', bpy.data.lights.new('sun', 'SUN'))
    sun.data.energy = 2.6
    sun.data.angle = math.radians(12)
    sun.rotation_euler = Vector((0.55, -0.6, -1)).to_track_quat('-Z', 'Y').to_euler()
    scene.collection.objects.link(sun)

    camera = bpy.data.objects.new('camera', bpy.data.cameras.new('camera'))
    camera.data.type = 'ORTHO'
    camera.location = (0, 0, 100)
    camera.data.clip_end = 500
    scene.collection.objects.link(camera)
    scene.camera = camera
    return scene


def load(path, at=(0, 0), up=0, scale=1, turn=0, tilt=0):
    before = set(bpy.data.objects)
    bpy.ops.import_scene.gltf(filepath=str(path))
    added = [o for o in bpy.data.objects if o not in before]
    move = Matrix.Translation((at[0], -at[1], up)) @ Matrix.Rotation(math.radians(turn), 4, 'Z') \
        @ Matrix.Rotation(math.radians(tilt), 4, 'X') @ Matrix.Scale(scale, 4)
    for o in added:
        if o.parent is None:
            o.matrix_world = move @ o.matrix_world
    return added


def bounds(objects):
    bpy.context.view_layer.update()
    points = [o.matrix_world @ Vector(c) for o in objects if o.type == 'MESH' for c in o.bound_box]
    return [min(p[i] for p in points) for i in (0, 1)], [max(p[i] for p in points) for i in (0, 1)]


def without_floor(image, polygons, shadow):
    scale = 4
    mask = Image.new('L', (image.width * scale, image.height * scale))
    for p in polygons:
        ImageDraw.Draw(mask).polygon([(x * mask.width, y * mask.height) for x, y in p], fill=255)
    mask = np.asarray(mask.resize(image.size, Image.LANCZOS), float)[..., None] / 255
    px = np.asarray(image, float)
    under = np.zeros_like(px)
    if shadow:
        grey = px[..., :3].mean(-1)
        under[..., 3] = np.clip(1 - grey / np.median(grey), 0, 1) * 255
    alpha = px[..., 3:] * mask + under[..., 3:] * (1 - mask)
    color = px[..., :3] * px[..., 3:] * mask / np.maximum(alpha, 1)
    return Image.fromarray(np.clip(np.concatenate([color, alpha], -1), 0, 255).astype('uint8'), 'RGBA')


def finish(path, recolor, cut=None, shadow=False):
    image = Image.open(path).convert('RGBA')
    if recolor:
        alpha = image.getchannel('A')
        h, sat, val = (np.asarray(c, float) for c in image.convert('RGB').convert('HSV').split())
        degrees = h * 360 / 255
        new = [h.copy(), sat.copy(), val.copy()]
        for hue, target in recolor.items():
            if hue == 'wood':
                inside = (degrees >= WOOD[0][0]) & (degrees < WOOD[0][1]) & (sat >= WOOD[1][0]) & (sat < WOOD[1][1])
            else:
                low, high = HUES[hue]
                inside = (degrees >= low) & (degrees < high) if low < high else (degrees >= low) | (degrees < high)
                inside &= sat > 40
            if not inside.any():
                continue
            rgb = Image.new('RGB', (1, 1), target).convert('HSV').getpixel((0, 0))
            # Keep the shading: only the typical colour moves to the target.
            new[0][inside] = rgb[0]
            new[1][inside] = sat[inside] * rgb[1] / np.median(sat[inside])
            new[2][inside] = val[inside] * rgb[2] / np.median(val[inside])
        merged = Image.merge('HSV', [Image.fromarray(np.clip(c, 0, 255).astype('uint8')) for c in new]).convert('RGB')
        merged.putalpha(alpha)
        image = merged
    if cut:
        image = without_floor(image, cut, shadow)
    # 256 colours look the same at this size and take a third of the space.
    image.quantize(256, method=Image.Quantize.FASTOCTREE, dither=Image.Dither.FLOYDSTEINBERG).save(path, optimize=True)


def find(files, reference):
    folder, _, name = reference.rpartition(':')
    for f in files:
        if f.name.split('.')[0] == name and folder in str(f):
            return f
    sys.exit(f'No model called {reference}')


def main(catalogue, models, output, *only):
    models = pathlib.Path(models)
    output = pathlib.Path(output)
    output.mkdir(parents=True, exist_ok=True)
    files = sorted(f for f in models.rglob('*') if f.suffix in ('.glb', '.gltf'))
    scene = setup()
    catalogue = json.loads(pathlib.Path(catalogue).read_text())
    common = catalogue.get('_all', {}).get('recolor', {})
    for name, spec in catalogue.items():
        if name.startswith('_') or (only and not any(name.startswith(o) for o in only)):
            continue
        objects = []
        for model in spec['models']:
            model = {'file': model} if isinstance(model, str) else model
            objects += load(find(files, model['file']), **{k: v for k, v in model.items() if k != 'file'})
        low, high = bounds(objects)
        width, depth = spec['size']
        # Units per cell that make the longest side fit; the camera frames exactly the cells.
        unit = max((high[0] - low[0]) / width, (high[1] - low[1]) / depth) / spec.get('fill', 0.9)
        scene.camera.location.x = (low[0] + high[0]) / 2
        scene.camera.location.y = (low[1] + high[1]) / 2
        scene.camera.data.ortho_scale = unit * max(width, depth)
        if spec.get('align') == 'back':
            scene.camera.location.y = high[1] + unit * (WALL - depth / 2)
        scene.render.resolution_x = width * CELL
        scene.render.resolution_y = depth * CELL
        scene.render.filepath = str(output / f'{name}.png')
        bpy.ops.render.render(write_still=True)
        finish(output / f'{name}.png', {**common, **spec.get('recolor', {})},
               spec.get('cut'), spec.get('floor') == 'shadow')
        for o in objects:
            bpy.data.objects.remove(o, do_unlink=True)


if __name__ == '__main__':
    main(*sys.argv[1:])
