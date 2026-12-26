// Servidor de desenvolvimento do painel: recompila o React a cada edição
// (esbuild em watch), serve index.html e /assets/ e repassa /api/ para a API
// Clojure local, como o nginx faz em produção.
//
//   API_URL=http://127.0.0.1:8080 PORT=5173 node frontend/dev-server.mjs
import { createServer, request } from 'node:http';
import { readFile } from 'node:fs/promises';
import { dirname, extname, join, normalize } from 'node:path';
import { fileURLToPath } from 'node:url';
import * as esbuild from 'esbuild';

const root = dirname(fileURLToPath(import.meta.url));
const dist = join(root, 'dist');
const api = new URL(process.env.API_URL ?? 'http://127.0.0.1:8080');
const port = Number(process.env.PORT ?? 5173);
const types = { '.js': 'text/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8', '.map': 'application/json' };

const context = await esbuild.context({
  entryPoints: [join(root, 'src/app.jsx')], bundle: true, format: 'esm', target: 'es2020',
  outdir: dist, sourcemap: true, logLevel: 'info',
  define: { 'process.env.NODE_ENV': '"development"' },
});
await context.watch();

function proxy(req, res) {
  const upstream = request({
    hostname: api.hostname, port: api.port, method: req.method, path: req.url,
    headers: { ...req.headers, host: req.headers.host, 'x-real-ip': req.socket.remoteAddress },
  }, answer => {
    res.writeHead(answer.statusCode, answer.headers);
    answer.pipe(res);
  });
  upstream.on('error', () => {
    res.writeHead(502, { 'content-type': 'application/json' });
    res.end(JSON.stringify({ error: 'api-unavailable', message: `API fora do ar em ${api.origin}. Rode make run.` }));
  });
  req.pipe(upstream);
}

async function file(res, path, type) {
  try {
    const body = await readFile(path);
    res.writeHead(200, { 'content-type': type, 'cache-control': 'no-cache' });
    res.end(body);
  } catch {
    res.writeHead(404, { 'content-type': 'text/plain; charset=utf-8' });
    res.end('não encontrado');
  }
}

createServer((req, res) => {
  const { pathname } = new URL(req.url, 'http://localhost');
  if (pathname === '/api' || pathname.startsWith('/api/')) return proxy(req, res);
  if (pathname.startsWith('/assets/')) {
    const name = normalize(pathname.slice('/assets/'.length)).replace(/^(\.\.[/\\])+/, '');
    return file(res, join(dist, name), types[extname(name)] ?? 'application/octet-stream');
  }
  return file(res, join(root, 'index.html'), 'text/html; charset=utf-8');
}).listen(port, '127.0.0.1', () => {
  console.log(`painel em http://127.0.0.1:${port} (API: ${api.origin})`);
});
