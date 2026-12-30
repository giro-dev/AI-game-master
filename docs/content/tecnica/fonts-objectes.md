---
title: "Fonts d'objectes"
description: "D'on treure mobles i objectes per als paquets de món, i què permet cada llicència."
weight: 96
---

Revisat el 30 de desembre de 2026. Les llicències canvien: comprova-les abans d'afegir res. Això no és assessorament legal.

La pregunta clau no és si un recurs és gratuït, sinó **si es pot redistribuir dins d'un programa**. El repositori és públic i el servidor munta mapes automàticament.

## Es poden incloure al repositori (CC0)

| Font | Què té | Format | Estil |
|---|---|---|---|
| [KayKit Dungeon Remastered](https://github.com/KayKit-Game-Assets/KayKit-Dungeon-Remastered-1.0) | 200+ peces de masmorra i taverna | 3D | Dibuix animat |
| [KayKit Furniture Bits](https://github.com/KayKit-Game-Assets/KayKit-Furniture-Bits-1.0) | 50+ mobles moderns | 3D | Dibuix animat |
| KayKit [Restaurant](https://github.com/KayKit-Game-Assets/KayKit-Restaurant-Bits-1.0), [Halloween](https://github.com/KayKit-Game-Assets/KayKit-Halloween-Bits-1.0), [Medieval Hexagon](https://github.com/KayKit-Game-Assets/KayKit-Medieval-Hexagon-Pack-1.0), [City Builder](https://github.com/KayKit-Game-Assets/KayKit-City-Builder-Bits-1.0) | Cuina, cementiri, exterior medieval i ciutat moderna | 3D | Dibuix animat |
| KayKit [Adventurers](https://github.com/KayKit-Game-Assets/KayKit-Character-Pack-Adventures-1.0) i [Skeletons](https://github.com/KayKit-Game-Assets/KayKit-Character-Pack-Skeletons-1.0) | Personatges i esquelets, per a tokens | 3D | Dibuix animat |
| [Quaternius Fantasy Props MegaKit](https://quaternius.com/packs/fantasypropsmegakit.html) | 200+ objectes medievals; 60-70 % gratuït | 3D | Fantasia estilitzada |
| [Quaternius Medieval Village MegaKit](https://quaternius.com/packs/medievalvillagemegakit.html) | 300+ peces de poble | 3D | Fantasia estilitzada |
| [Kenney Furniture Kit](https://opengameart.org/content/furniture-kit) | 120 mobles, amb imatges des de dalt ja fetes | 3D i PNG | Molt senzill |
| [Poly Haven](https://polyhaven.com/models) | Mobles antics, objectes i textures; API oberta | 3D | Realista |

## Només amb permís de l'autor

| Font | Per què |
|---|---|
| [Forgotten Adventures](https://www.forgotten-adventures.net/info/) / FA Nexus | Prohibeix incrustar els recursos en programes de mapes, taules virtuals o qualsevol altre programari. |
| [2-Minute Tabletop](https://2minutetabletop.com/faq/license-and-attribution/) | CC BY-NC, però prohibeix distribuir els fitxers solts i fer-los servir en productes amb contingut generat per IA. |
| [CartographyAssets](https://cartographyassets.com/asset-tag/modern/) | Molts packs moderns, alguns gratuïts. Cada autor té la seva llicència. |
| [Tom Cartos](https://www.tomcartos.com/asset-gallery) | Packs temàtics, alguns gratuïts. Llicència per comprovar. |

FA Nexus es pot fer servir **a mà** dins de Foundry (v14) per decorar una escena ja importada.

## Generar-los a partir de models 3D

```bash
pip install bpy pillow numpy
python3 tools/scene-packs/render_models.py cataleg.json models/ sortida/
```

El catàleg diu quin model va a cada imatge, quantes caselles ocupa i, si cal, com es combinen (una taula amb cadires).
Totes les imatges surten amb la mateixa llum, vistes des de dalt, amb fons transparent i a punt per al `pack.yml`.
El paquet `fantasy-3d` està fet així: `tools/scene-packs/fantasy-3d.json` és un bon exemple de catàleg.

El que no surt de cap model es genera amb codi, amb la mateixa llum:

- `build_textures.py`: terres i parets, continus i de poc contrast.
- `build_nature.py`: arbres, arbustos, roques i pilars.
