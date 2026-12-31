---
title: "Paquets de món"
description: "Com donar a les escenes l'aspecte d'un món de joc sense tocar codi."
weight: 95
---

Un paquet de món defineix què hi pot haver en una escena i com es veu: mobles, terres, parets, llums, to general i tokens.
És una carpeta amb un `pack.yml` i imatges. **Afegir un món no demana programar.**

| Paquet | Sistemes | Contingut |
|---|---|---|
| `base` | — | Peces neutres. No es pot triar; serveix perquè altres l'ampliïn. |
| `fantasy` | La resta | Fantasia medieval, dibuixada amb codi. És el paquet per defecte. |
| `fantasy-3d` | D&D 5e, Pathfinder 2e… | Fantasia semirealista: terres i parets amb textura, vegetació pròpia i mobles de KayKit. 70 objectes. |
| `cthulhu-1920` | `CoC7` | Anys 20, amb imatges pròpies. |

## On van

- Els del projecte: `master-server/src/main/resources/scene-packs/<id>/`.
- Els teus: qualsevol carpeta, indicada amb la variable `SCENE_PACKS_DIR`. Cada subcarpeta amb un `pack.yml` és un paquet.

> El repositori és públic. Posa els packs comprats, o que no es puguin redistribuir, a la teva carpeta i no aquí.

Els paquets es llegeixen en arrencar. Si un dels teus té un error, s'ignora i el motiu surt al log.

## El més petit possible

```yaml
extends: cthulhu-1920
name: Arkham, actualitat
setting: >
  New England today. Mobile phones, laptops and modern cars.
props:
  gramophone: ~                      # fora
  sofa: { images: [sofa.png] }       # mateix moble, una altra imatge
  laptop: { images: [laptop.png], place: any }
```

`extends` hereta tot el paquet pare: només s'escriu el que canvia, i `~` elimina una entrada.

## Claus del manifest

| Clau | Què defineix |
|---|---|
| `setting` | Descripció del món per a la IA. És el que més influeix en el contingut. |
| `systems` | Identificadors de sistema de Foundry que fan servir aquest paquet per defecte. |
| `props` | Mobles i objectes. La IA només en pot demanar d'aquesta llista. |
| `aliases` | Noms alternatius. També tradueixen escenes d'un altre món: `hearth: fireplace`. |
| `floors` | Terres: `texture` i `cells` (caselles que cobreix una repetició; 4 per defecte). |
| `ground` | Terra de l'exterior. |
| `defaultFloors`, `walls`, `lights` | Per entorn: `building`, `dungeon`, `cave`, `outdoor`. Si en falta un, es fa servir `building`. |
| `finish` | Desgast dels terres. Vegeu [Acabat](#acabat). |
| `ambient` | `saturation`, `contrast`, `tint`, `tintStrength`. Unifica imatges d'orígens diferents. |
| `tokens` | Colors, lletra i saturació dels tokens automàtics. |

### Mobles

```yaml
piano:
  images: [piano-1.png, piano-2.png]  # variants; se'n tria una segons la posició
  size: [2, 1]         # caselles: al llarg de l'esquena, i de l'esquena cap endavant
  place: wall          # wall, corner, center o any
  blocking: true       # false: s'hi pot caminar per sobre (catifes)
  cover: false         # true: a Foundry talla el pas i la visió (columnes, arbres)
  coverInset: 0.2      # amb cover: caselles entre la vora del moble i la part que talla el pas (el tronc d'un arbre)
  symmetric: false     # true: les repetides es col·loquen en mirall
  rotates: true        # false: sempre mira cap avall (làpides en filera)
  light: { bright: 3, dim: 6, color: "#ffdca0", animation: torch }  # radis en caselles
```

## Imatges

- PNG o JPEG. WebP no, perquè Java no el llegeix sense afegir una llibreria.
- **L'esquena del moble a dalt**, amb fons transparent i sense ombra: la posa el motor.
- Les proporcions han de ser les de `size`. Recomanat: 160 píxels per casella.
- Llum des de dalt a l'esquerra, perquè totes les peces combinin.
- Les textures de terra han de ser contínues pels quatre costats.

### Parets

`walls: { building: { pieces: carpeta } }`, amb imatges quadrades d'una casella, centrades a la línia de la graella i dibuixades en horitzontal:

| Fitxer | Peça |
|---|---|
| `straight.png` | Tram recte |
| `end.png` | Final, amb el braç obert cap a la dreta |
| `corner.png` | Cantonada: dreta i avall |
| `tee.png` | T: dreta, avall i esquerra |
| `cross.png` | Creu |
| `door.png`, `window.png` | Porta i finestra |
| `locked_door.png` | Porta tancada; opcional |

El motor les gira.

Una opció més senzilla és una sola textura: `walls: { building: { texture: walls/timber.jpg, width: 0.24, cells: 8 } }`.
La imatge és una tira horitzontal que es repeteix al llarg de la paret: `cells` caselles de llargada i tan alta com el gruix (`width`).
El motor hi posa volum, ombra, cantonades, portes i finestres.

Sense `pieces` ni `texture`, la paret és un traç amb `color` i `width`.

### Acabat

`finish` fa que el terra sembli usat en comptes d'enrajolat. Funciona amb qualsevol textura. Els valors van de 0 (res) a 1, i sense `finish` no canvia res.

| Clau | Efecte |
|---|---|
| `edges` | Vores irregulars entre els terres de l'exterior |
| `dirt` | Brutícia al peu de les parets interiors |
| `variation` | Taques grans de llum i color, que amaguen la repetició |
| `worn` | Terra que surt on l'exterior està trepitjat: vora els edificis i davant de les portes |

Només canvia la imatge: ni parets, ni llums, ni posicions.

## Quin paquet es fa servir

1. El que es tria a la finestra Scene Studio.
2. El fixat per al món de Foundry.
3. El que té el sistema de joc a `systems`.
4. `fantasy`.

**New layout** també serveix per redibuixar la mateixa escena en un altre món. Els objectes sense equivalent s'ometen i surt un avís.
