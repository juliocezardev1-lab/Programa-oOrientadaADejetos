import { createServer } from 'node:http';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { openDatabase, seedDatabase } from './database.js';
import { AuthService } from './services/auth-service.js';
import { AuthorizationService } from './services/authorization-service.js';
import { ApiError } from './services/errors.js';
import { routes } from './routes.js';
import { execute } from './controllers/authorization-controller.js';

const files = {
  '/': ['index.html', 'text/html; charset=utf-8'],
  '/app.js': ['app.js', 'text/javascript; charset=utf-8'],
  '/styles.css': ['styles.css', 'text/css; charset=utf-8'],
};

async function readBody(request) {
  const chunks = [];
  let length = 0;
  for await (const chunk of request) {
    length += chunk.length;
    if (length > 65_536) throw new ApiError(413, 'Requisição muito grande.');
    chunks.push(chunk);
  }
  if (length === 0) return {};
  if (!String(request.headers['content-type'] || '').toLowerCase().startsWith('application/json')) {
    throw new ApiError(415, 'Envie dados em application/json.');
  }
  try {
    const body = JSON.parse(Buffer.concat(chunks).toString('utf8'));
    if (!body || typeof body !== 'object' || Array.isArray(body)) throw new Error();
    return body;
  } catch { throw new ApiError(400, 'JSON inválido.'); }
}

function tokenFrom(request) {
  return String(request.headers.cookie || '').split(';').map(part => part.trim())
    .find(part => part.startsWith('sessao='))?.slice(7) || '';
}

export function createApplication({ filename = ':memory:', clock = Date.now, seed = true } = {}) {
  const db = openDatabase(filename);
  try { if (seed) seedDatabase(db); }
  catch (error) { db.close(); throw error; }
  const auth = new AuthService(db, clock);
  const service = new AuthorizationService(db, clock);
  const server = createServer(async (request, response) => {
    response.setHeader('X-Content-Type-Options', 'nosniff');
    response.setHeader('Cache-Control', 'no-store');
    response.setHeader('Content-Security-Policy', "default-src 'self'; script-src 'self'; style-src 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'");
    try {
      const url = new URL(request.url, 'http://localhost');
      if (request.method === 'GET' && files[url.pathname]) {
        const [filename, type] = files[url.pathname];
        response.writeHead(200, { 'Content-Type': type });
        response.end(readFileSync(new URL(`../public/${filename}`, import.meta.url)));
        return;
      }
      const route = routes.find(([method, pattern]) => request.method === method && pattern.test(url.pathname));
      if (!route) {
        if (routes.some(([, pattern]) => pattern.test(url.pathname))) throw new ApiError(405, 'Método HTTP não permitido.');
        throw new ApiError(404, 'Rota não encontrada.');
      }
      if (request.method !== 'GET' && request.headers.origin && request.headers.origin !== `http://${request.headers.host}`) {
        throw new ApiError(403, 'Origem da requisição recusada.');
      }
      const [, pattern, action, publicRoute] = route;
      const token = tokenFrom(request);
      const user = publicRoute ? null : auth.authenticate(token);
      const body = await readBody(request);
      let result;
      if (action === 'login') {
        const login = auth.login(body, request.socket.remoteAddress || 'local');
        response.setHeader('Set-Cookie', `sessao=${login.token}; HttpOnly; SameSite=Strict; Path=/; Max-Age=28800`);
        result = { status: 200, data: { usuario: login.user } };
      } else if (action === 'session') result = { status: 200, data: { usuario: user } };
      else if (action === 'logout') {
        auth.logout(token);
        response.setHeader('Set-Cookie', 'sessao=; HttpOnly; SameSite=Strict; Path=/; Max-Age=0');
        result = { status: 204 };
      } else {
        result = execute(action, { user, body, id: Number(pattern.exec(url.pathname)[1]), query: url.searchParams }, service);
      }
      response.writeHead(result.status, { 'Content-Type': 'application/json; charset=utf-8' });
      response.end(result.status === 204 ? undefined : JSON.stringify(result.data));
    } catch (error) {
      const status = error instanceof ApiError ? error.status : error.code?.includes('SQLITE_BUSY') ? 503 : 500;
      response.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8' });
      response.end(JSON.stringify({ erro: error instanceof ApiError ? error.message : 'Falha ao concluir a operação. Os dados confirmados foram preservados.' }));
    }
  });
  server.requestTimeout = 15_000;
  server.headersTimeout = 10_000;
  let closed = false;
  return {
    server, db,
    async close() {
      if (closed) return;
      closed = true;
      await new Promise((accept, reject) => server.close(error => error && error.code !== 'ERR_SERVER_NOT_RUNNING' ? reject(error) : accept()));
      db.close();
    },
  };
}

if (process.argv[1] && import.meta.url === pathToFileURL(resolve(process.argv[1])).href) {
  try {
    const fallback = fileURLToPath(new URL('../data/autorizacoes.sqlite', import.meta.url));
    const application = createApplication({ filename: resolve(process.env.DB_PATH || fallback) });
    const host = process.env.HOST || '127.0.0.1';
    const port = Number(process.env.PORT || 3000);
    if (!Number.isInteger(port) || port < 1024 || port > 65535) throw new Error('Informe uma porta entre 1024 e 65535.');
    application.server.once('error', async error => {
      console.error(error.code === 'EADDRINUSE' ? 'A porta já está em uso. Defina PORT para outra porta.' : 'Não foi possível iniciar o servidor.');
      await application.close(); process.exitCode = 1;
    });
    application.server.listen(port, host, () => console.log(`Painel disponível em http://${host}:${port}`));
    const stop = () => application.close().then(() => process.exit(0));
    process.once('SIGINT', stop);
    process.once('SIGTERM', stop);
  } catch (error) { console.error(error.message); process.exitCode = 1; }
}
