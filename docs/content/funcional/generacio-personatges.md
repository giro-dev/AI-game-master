---
title: "Generació de personatges"
description: "Crea un actor amb l’esquema del sistema de joc actiu."
weight: 30
---

El panell **Generador** permet triar un tipus d’actor, seleccionar els camps que es volen omplir i descriure el personatge. El mòdul extreu l’esquema de Foundry i el transforma en un *blueprint* amb els camps i les restriccions del sistema actiu.

## Flux

1. Tria el tipus d’actor i els camps a generar; pots inspeccionar el blueprint abans d’enviar-lo.
2. Escriu el concepte del personatge. El panell adjunta el blueprint i, si n’hi ha, un personatge de referència del mateix sistema i tipus d’actor. També pot construir una referència implícita a partir dels actors disponibles.
3. El servidor genera el concepte, omple els camps i proposa objectes d’equipament en passos separats.
4. El panell mostra el progrés rebut per WebSocket i valida les dades contra el blueprint.
5. Revisa el resultat i crea l’actor a Foundry o exporta’n el JSON.

El GM pot seleccionar un actor existent com a referència des del menú contextual d’un actor. Una referència guardada s’utilitza com a plantilla estructural, no com a actor nou.

## Retrat

La casella **Generate a portrait** decideix si també es crea una imatge. Es pinta en paral·lel amb la resta, es mostra al resultat i, en crear l’actor, es puja a `worlds/<món>/ai-gm/portraits` i s’assigna a la fitxa i al token. Si falla, el personatge es genera igualment. El model es pot canviar amb la variable `PORTRAIT_MODEL`, i la qualitat i la mida, a `game-master.portraits`.

## Habilitats i objectes dels compendis

Si el món té compendis d’objectes (del sistema, de mòduls o del món mateix), la IA hi tria les habilitats, els encanteris o l’equip en lloc d’inventar-se’ls. Cada objecte es copia del compendi, amb la icona i les fórmules, i només en canvien els valors propis del personatge, com els punts gastats en una habilitat.

- Els punts es calculen a partir dels atributs i de les regles dels manuals importats. Són una proposta: convé repassar-ne el total.
- Un personatge de referència, o si no n’hi ha, un actor d’exemple del sistema, indica quins objectes té qualsevol personatge (per exemple, les habilitats comunes de Call of Cthulhu).
- Un tipus d’objecte amb menys de cinc entrades es considera una mostra i no s’ofereix. Els tipus que no són a cap compendi els continua escrivint la IA.
- Alguns sistemes obren un diàleg en afegir certs objectes, com la llengua pròpia a Call of Cthulhu.
- El model es configura a `game-master.routing.operations.item-selector`.

## Compatibilitat amb els sistemes de joc

Cal Foundry 14. El mòdul no conté codi específic per a cap sistema:

- Els tipus d’actor i els camps surten del `DataModel` del sistema o, si no en té, del seu `template.json`. No cal que el món ja tingui actors.
- Si hi ha un personatge de referència o actors del mateix tipus fets a mà (no els generats per la IA), completen el que l’esquema no diu: camps que comencen buits, llistes i objectes de contingut lliure.
- Abans de crear l’actor, cada valor es converteix al tipus del camp i es comprova amb les regles del sistema. Un valor incorrecte es descarta i s’avisa (el detall surt a la consola), però no impedeix crear el personatge.
- No es demanen a la IA identificadors de documents, rutes de fitxers ni llistes d’estructura desconeguda.

Per a casos particulars, una *skill* de sistema pot afegir, treure o corregir camps.

## Explicació i lots

El mòdul també pot demanar una explicació narrativa d’un personatge existent. El controlador exposa una operació de generació per lots (`/gm/character/generate/batch`): rep fins a 10 personatges, els genera seqüencialment amb variacions del prompt i retorna els resultats i errors.

Fonts: [generate-panel.ts](https://github.com/giro-dev/AI-game-master/blob/main/master-foundry/src/ui/generate-panel.ts), [servei frontend de generació](https://github.com/giro-dev/AI-game-master/blob/main/master-foundry/src/services/character-generation-service.ts), [CharacterGenerationController](https://github.com/giro-dev/AI-game-master/blob/main/master-server/src/main/java/dev/agiro/masterserver/controller/CharacterGenerationController.java), [CharacterGenerationService](https://github.com/giro-dev/AI-game-master/blob/main/master-server/src/main/java/dev/agiro/masterserver/service/CharacterGenerationService.java).
