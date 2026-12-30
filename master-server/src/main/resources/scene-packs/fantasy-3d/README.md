# Fantasy 3D

Images rendered from above from 3D models by **Kay Lousberg** (KayKit, www.kaylousberg.com), released as
[CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/): free to use, change and redistribute.

| Repository (github.com/KayKit-Game-Assets) | Commit |
|---|---|
| KayKit-Character-Pack-Adventures-1.0 | 672074b73b |
| KayKit-Character-Pack-Skeletons-1.0 | 15b62b9bad |
| KayKit-City-Builder-Bits-1.0 | 63976910ca |
| KayKit-Dungeon-Remastered-1.0 | b0ca9bd96a |
| KayKit-Furniture-Bits-1.0 | 96d5930a8d |
| KayKit-Halloween-Bits-1.0 | 6dc69bf6b2 |
| KayKit-Medieval-Hexagon-Pack-1.0 | 84fa4e91af |
| KayKit-Restaurant-Bits-1.0 | 153c8a7535 |

To build them again, clone those repositories into one folder and run, from the root of this project:

    pip install bpy pillow numpy
    python3 tools/scene-packs/render_models.py tools/scene-packs/fantasy-3d.json <folder> <output>

Add a name at the end to render only the props that start with it.
