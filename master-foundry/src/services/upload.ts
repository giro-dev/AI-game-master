/** Uploads to the folder of the current world. */

const picker = (): any => (foundry as any).applications.apps.FilePicker.implementation;

export const slug = (text: string): string =>
    text.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase()
        .replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '') || 'file';

/** Saves a file in the world's folder and returns its path. */
export async function upload(blob: Blob, folder: string, fileName: string): Promise<string> {
    let path = `worlds/${game.world.id}`;
    for (const part of folder.split('/')) {
        path += `/${part}`;
        // Fails when the folder is already there; a real problem shows up in the upload below.
        await picker().createDirectory('data', path).catch(() => undefined);
    }
    const result = await picker().upload('data', path, new File([blob], fileName, { type: blob.type }), {}, { notify: false });
    if (!result?.path) throw new Error(`Could not upload ${fileName}`);
    return result.path;
}
