import { once } from 'node:events';
import { access, readFile } from 'node:fs/promises';
import { createServer } from 'node:http';
import { extname, isAbsolute, relative, resolve, sep } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const host = '127.0.0.1';
const publicDir = fileURLToPath(new URL('../public/', import.meta.url));
const contentTypes = {
  '.css': 'text/css; charset=utf-8',
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.map': 'application/json; charset=utf-8',
};

async function serve(request, response) {
  if (request.method !== 'GET' && request.method !== 'HEAD') {
    response.writeHead(405, { Allow: 'GET, HEAD' }).end();
    return;
  }

  let pathname;
  try {
    pathname = decodeURIComponent(new URL(request.url, `http://${host}`).pathname);
  } catch {
    response.writeHead(400).end();
    return;
  }

  const file = resolve(publicDir, `.${pathname === '/' ? '/index.html' : pathname}`);
  const fromRoot = relative(publicDir, file);
  if (isAbsolute(fromRoot) || fromRoot === '..' || fromRoot.startsWith(`..${sep}`)) {
    response.writeHead(404).end();
    return;
  }

  try {
    const content = await readFile(file);
    response.writeHead(200, {
      'Cache-Control': 'no-store',
      'Content-Length': content.length,
      'Content-Type': contentTypes[extname(file)] ?? 'application/octet-stream',
    }).end(request.method === 'HEAD' ? undefined : content);
  } catch (error) {
    response.writeHead(['ENOENT', 'ENOTDIR', 'EISDIR'].includes(error.code) ? 404 : 500).end();
  }
}

// Playwright gets an OS-assigned loopback port and always calls close on teardown.
export async function startStaticServer(port = 0) {
  const server = createServer(serve);
  await once(server.listen({ host, port }), 'listening');
  return {
    url: `http://${host}:${server.address().port}`,
    close: () => new Promise((done, reject) => {
      server.close((error) => error ? reject(error) : done());
    }),
  };
}

if (process.argv[1] && pathToFileURL(process.argv[1]).href === import.meta.url) {
  const port = Number(process.argv[2] ?? 8765);
  if (!Number.isInteger(port) || port < 0 || port > 65535) {
    throw new Error('Usage: npm run preview -- [port (0–65535)]');
  }
  await access(resolve(publicDir, 'js/main.js')).catch((error) => {
    if (error.code === 'ENOENT') throw new Error('Run npm run build before preview.', { cause: error });
    throw error;
  });
  const { url } = await startStaticServer(port);
  console.log(`Quicksilver runtime lab: ${url}`);
}
