/** Simple round token with the creature's initials, for creatures that have no art yet. */

import type { Disposition } from '../types/scene.js';

const RING: Record<Disposition, string> = { hostile: '#b3322c', neutral: '#c9a13b', friendly: '#3f8f57' };

export function initials(name: string): string {
    const words = name.trim().split(/\s+/).filter(w => /^[\p{L}\p{N}]/u.test(w));
    const letters = words.length > 1 ? words[0][0] + words[words.length - 1][0] : (words[0] ?? '?').slice(0, 2);
    return letters.toUpperCase();
}

export async function drawToken(name: string, disposition: Disposition): Promise<Blob> {
    const size = 400;
    const canvasEl = document.createElement('canvas');
    canvasEl.width = canvasEl.height = size;
    const g = canvasEl.getContext('2d');
    if (!g) throw new Error('Canvas is not available');

    let hash = 0;
    for (const ch of name) hash = (hash * 31 + ch.charCodeAt(0)) >>> 0;
    const hue = hash % 360;

    const fill = g.createRadialGradient(size * 0.4, size * 0.35, size * 0.05, size / 2, size / 2, size / 2);
    fill.addColorStop(0, `hsl(${hue} 32% 46%)`);
    fill.addColorStop(1, `hsl(${hue} 38% 18%)`);
    const circle = (radius: number): void => { g.beginPath(); g.arc(size / 2, size / 2, radius, 0, Math.PI * 2); };

    circle(size * 0.47); g.fillStyle = '#17120d'; g.fill();
    circle(size * 0.42); g.fillStyle = fill; g.fill();
    circle(size * 0.44); g.lineWidth = size * 0.045; g.strokeStyle = RING[disposition] ?? RING.neutral; g.stroke();

    g.fillStyle = '#f4ecd8';
    g.font = `bold ${size * 0.36}px Signika, sans-serif`;
    g.textAlign = 'center';
    g.textBaseline = 'middle';
    g.fillText(initials(name), size / 2, size * 0.52);

    return new Promise((resolve, reject) =>
        canvasEl.toBlob(blob => blob ? resolve(blob) : reject(new Error('Token image failed')), 'image/png'));
}
