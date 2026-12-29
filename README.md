# AI Game Master

Assistent de direcció de joc amb IA per a **Foundry VTT**: generació de personatges i objectes, consulta de manuals (RAG), direcció d'aventures i veu.

| Directori | Què hi ha |
|---|---|
| `master-server/` | Backend: Java 21, Spring Boot, Spring AI |
| `master-foundry/` | Mòdul de Foundry VTT (`ai-gm`), TypeScript |
| `docs/` | Web de documentació (Hugo) |

## Arrencada ràpida

```bash
# Backend: arrenca també PostgreSQL, OpenSearch, Whisper i Piper amb Docker Compose
export OPENAI_API_KEY=...
export OPENAI_PROJECT_ID=...   # opcional
cd master-server && ./gradlew bootRun

# Mòdul de Foundry
cd master-foundry && npm ci && npm run build
```

Enllaça `master-foundry/` a `Data/modules/ai-gm` de Foundry, activa el mòdul i posa-hi l'URL del servidor (per defecte `http://localhost:8080`).

> Whisper fa servir una imatge CUDA i reserva una GPU NVIDIA.

> El servidor no té autenticació: no l'exposis a Internet.

## Tests

```bash
cd master-server && ./gradlew test    # necessita PostgreSQL i OpenSearch en marxa
cd master-foundry && npm run build
```

## Documentació

- [Documentació tècnica](docs/content/tecnica/_index.md)
- [Generació de mapes i escenes](docs/content/tecnica/generacio-escenes.md) (disseny, encara no implementat)
- [Punts de millora](docs/content/millores/_index.md)
