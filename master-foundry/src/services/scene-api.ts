import type { ScenePackList, SceneRequest, SceneResult } from '../types/scene.js';

export async function generateScene(serverUrl: string, request: SceneRequest): Promise<SceneResult> {
    const response = await fetch(`${serverUrl}/api/scenes/generate`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(request),
    });
    if (!response.ok) {
        const body = await response.json().catch(() => null);
        throw new Error(body?.error ?? `Server ${response.status}`);
    }
    return response.json();
}

export async function fetchScenePacks(serverUrl: string, systemId: string): Promise<ScenePackList> {
    const response = await fetch(`${serverUrl}/api/scenes/packs?systemId=${encodeURIComponent(systemId)}`);
    if (!response.ok) throw new Error(`Server ${response.status}`);
    return response.json();
}
