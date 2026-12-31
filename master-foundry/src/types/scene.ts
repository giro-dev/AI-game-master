/** TypeScript side of the backend's canonical scene. Positions and radii are in grid cells. */

export type WallKind = 'WALL' | 'WINDOW' | 'DOOR' | 'LOCKED_DOOR' | 'SECRET_DOOR';
export type Disposition = 'hostile' | 'neutral' | 'friendly';

export interface Cell { col: number; row: number; }

export interface SceneToken extends Cell {
    id: string;
    name: string;
    roomId: string;
    size: number;
    disposition: Disposition;
    hidden: boolean;
}

export interface SceneDefinition {
    schemaVersion: string;
    id: string;
    name: string;
    description: string;
    environment: string;
    darkness: number;
    globalLight: boolean;
    grid: { columns: number; rows: number; cellSize: number };
    rooms: Array<{ id: string; name: string; description: string; floor: string; outdoor: boolean; corridor: boolean; dark: boolean; cells: Cell[] }>;
    walls: Array<{ id: string; x1: number; y1: number; x2: number; y2: number; kind: WallKind }>;
    lights: Array<{ id: string; x: number; y: number; bright: number; dim: number; color: string; animation: string | null }>;
    props: Array<Cell & { type: string; roomId: string; width: number; height: number; rotation: number; blocking: boolean; cover: boolean; coverInset: number }>;
    tokens: SceneToken[];
    partyStart: Cell[];
}

export interface TokenStyle {
    hostile: string;
    neutral: string;
    friendly: string;
    text: string;
    font: string;
    saturation: number;
}

export interface ScenePackInfo { id: string; name: string; tokens: TokenStyle; }

export interface ScenePackList { suggested: string; packs: ScenePackInfo[]; }

export interface SceneResult {
    pack: ScenePackInfo;
    /** Opaque to the client: send it back to lay out the same content again. */
    plan: any;
    seed: number;
    scene: SceneDefinition;
    imageMimeType: string;
    /** Base64. */
    image: string;
    warnings: string[];
}

export interface SceneRequest {
    prompt?: string;
    language?: string;
    systemId?: string;
    packId?: string;
    plan?: any;
    seed?: number;
    actors?: Array<{ name: string; size: number }>;
}
