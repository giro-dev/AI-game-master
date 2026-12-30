#!/usr/bin/env python3
"""Renders 3D models from above as scene pack props. Needs Blender as a module: pip install bpy

    python3 render_models.py catalogue.json models_dir output_dir

The catalogue maps each output image to one model or several:

    {
      "barrel-1": {"size": [1, 1], "models": ["barrel_large.glb"]},
      "table-1":  {"size": [2, 2], "models": [
          {"file": "table.gltf"},
          {"file": "chair.gltf", "at": [0, 1.2], "turn": 180}]}
    }

size   cells of the prop, [along its back, back to front]; the models are scaled to fit
at     offset in model units, [right, towards the front]
turn   degrees anticlockwise seen from above, for models whose back is not at the top
fill   share of the cells the prop takes, 0.9 by default
"""
import json
import math
import pathlib
import sys

import bpy
from mathutils import Matrix, Vector

CELL = 160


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


def load(path, at=(0, 0), turn=0):
    before = set(bpy.data.objects)
    bpy.ops.import_scene.gltf(filepath=str(path))
    added = [o for o in bpy.data.objects if o not in before]
    move = Matrix.Translation((at[0], -at[1], 0)) @ Matrix.Rotation(math.radians(turn), 4, 'Z')
    for o in added:
        if o.parent is None:
            o.matrix_world = move @ o.matrix_world
    return added


def bounds(objects):
    bpy.context.view_layer.update()
    points = [o.matrix_world @ Vector(c) for o in objects if o.type == 'MESH' for c in o.bound_box]
    return [min(p[i] for p in points) for i in (0, 1)], [max(p[i] for p in points) for i in (0, 1)]


def main(catalogue, models, output):
    models = pathlib.Path(models)
    output = pathlib.Path(output)
    output.mkdir(parents=True, exist_ok=True)
    files = {f.name: f for f in models.rglob('*') if f.suffix in ('.glb', '.gltf')}
    scene = setup()
    for name, spec in json.loads(pathlib.Path(catalogue).read_text()).items():
        objects = []
        for model in spec['models']:
            model = {'file': model} if isinstance(model, str) else model
            objects += load(files[model['file']], model.get('at', (0, 0)), model.get('turn', 0))
        low, high = bounds(objects)
        width, depth = spec['size']
        # Units per cell that make the longest side fit; the camera frames exactly the cells.
        unit = max((high[0] - low[0]) / width, (high[1] - low[1]) / depth) / spec.get('fill', 0.9)
        scene.camera.location.x = (low[0] + high[0]) / 2
        scene.camera.location.y = (low[1] + high[1]) / 2
        scene.camera.data.ortho_scale = unit * max(width, depth)
        scene.render.resolution_x = width * CELL
        scene.render.resolution_y = depth * CELL
        scene.render.filepath = str(output / f'{name}.png')
        bpy.ops.render.render(write_still=True)
        for o in objects:
            bpy.data.objects.remove(o, do_unlink=True)


if __name__ == '__main__':
    main(*sys.argv[1:4])
