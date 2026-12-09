import { fileURLToPath } from 'node:url';

export const workbenchDir = fileURLToPath(new URL('../public/', import.meta.url));
export const labDir = fileURLToPath(new URL('../../qs-lab/public/', import.meta.url));
