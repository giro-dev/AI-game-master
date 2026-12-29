import type { SceneRequest, SceneResult } from '../types/scene.js';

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
