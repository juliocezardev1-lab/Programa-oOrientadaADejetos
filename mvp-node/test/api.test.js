import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { createApplication } from '../src/server.js';
import { seedDatabase } from '../src/database.js';

async function setup(t, examples = false) {
  const directory = mkdtempSync(join(tmpdir(), 'pdf-mvp-'));
  const filename = join(directory, 'teste.sqlite');
  const clock = { now: examples ? Date.now() : Date.parse('2026-11-23T12:39:00Z') };
  let app = createApplication({ filename, clock: () => clock.now });
  if (!examples) app.db.exec('DELETE FROM autorizacoes');
  const cookies = {};
  let origin;
  async function listen() {
    await new Promise(resolve => app.server.listen(0, '127.0.0.1', resolve));
    origin = `http://127.0.0.1:${app.server.address().port}`;
  }
  await listen();
  t.after(async () => { await app.close(); rmSync(directory, { recursive: true, force: true }); });
  async function request(method, path, body, role) {
    const response = await fetch(origin + path, {
      method, headers: { 'Content-Type': 'application/json', ...(cookies[role] ? { Cookie: cookies[role] } : {}) },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    return { status: response.status, data: response.status === 204 ? null : await response.json(), cookie: response.headers.get('set-cookie') };
  }
  async function ok(method, path, body, role, status = 200) {
    const result = await request(method, path, body, role);
    assert.equal(result.status, status, JSON.stringify(result.data));
    return result.data;
  }
  async function login(role) {
    const result = await request('POST', '/sessao', { login: role, senha: 'Teste123!2026' });
    assert.equal(result.status, 200);
    assert.match(result.cookie, /HttpOnly; SameSite=Strict/);
    cookies[role] = result.cookie.split(';')[0];
  }
  for (const role of ['professor', 'professor2', 'inspetor', 'pedagogia']) await login(role);
  async function create(aluno_id = 9, destino_id = 1, detail = '') {
    return (await ok('POST', '/autorizacoes', { aluno_id, destino_id, detalhe_destino: detail }, 'professor', 201)).autorizacao;
  }
  return {
    get app() { return app; }, clock, request, ok, create,
    async reopen() {
      await app.close(); app = createApplication({ filename, clock: () => clock.now });
      await listen(); await login('professor'); await login('inspetor');
    },
  };
}

test('seed contém usuários, turmas, alunos, quatro destinos e cenários reais de demonstração', async t => {
  const c = await setup(t, true);
  assert.equal(c.app.db.prepare('SELECT count(*) total FROM usuarios').get().total, 4);
  assert.equal(c.app.db.prepare('SELECT count(*) total FROM alunos').get().total, 12);
  assert.equal(c.app.db.prepare('SELECT count(*) total FROM turmas').get().total, 3);
  assert.equal(c.app.db.prepare('SELECT count(*) total FROM destinos').get().total, 4);
  assert.equal(c.app.db.prepare('SELECT count(*) total FROM autorizacoes').get().total, 6);
  assert.equal(seedDatabase(c.app.db), false);
  assert.deepEqual(c.app.db.prepare('PRAGMA foreign_key_check').all(), []);
  const list = await c.ok('GET', '/autorizacoes/ativas', undefined, 'inspetor');
  assert.equal(list.total, 4);
  assert.ok(list.autorizacoes.some(value => value.alerta === 'CRITICO'));
});

test('autenticação, verbos e códigos HTTP são aplicados nas rotas', async t => {
  const c = await setup(t);
  assert.equal((await c.request('GET', '/autorizacoes/ativas')).status, 401);
  assert.equal((await c.request('PUT', '/autorizacoes')).status, 405);
  assert.equal((await c.request('GET', '/inexistente')).status, 404);
  assert.equal((await c.request('POST', '/autorizacoes', {}, 'professor')).status, 400);
  assert.equal((await c.request('POST', '/autorizacoes', { aluno_id: 999, destino_id: 1 }, 'professor')).status, 404);
  assert.equal((await c.request('POST', '/autorizacoes', { aluno_id: 9, destino_id: 1 }, 'inspetor')).status, 403);
  assert.equal((await c.request('POST', '/autorizacoes', { aluno_id: 9, destino_id: 1 }, 'professor2')).status, 403);
  await c.ok('DELETE', '/sessao', undefined, 'inspetor', 204);
  assert.equal((await c.request('GET', '/autorizacoes/ativas', undefined, 'inspetor')).status, 401);
});

test('ficha registra professor, aluno, turma e destino e busca funciona com acentos', async t => {
  const c = await setup(t);
  const record = await c.create(10, 2);
  assert.equal(record.professor_id, 1);
  assert.equal(record.aluno_id, 10);
  assert.equal(record.turma_id, 3);
  assert.equal(record.destino_codigo, 'BIBLIOTECA');
  assert.equal(record.status, 'PENDENTE');
  assert.equal(record.criada_em, c.clock.now);
  assert.equal((await c.ok('GET', '/autorizacoes/ativas?busca=joao', undefined, 'inspetor')).total, 1);
  assert.equal((await c.ok('GET', '/autorizacoes/ativas?busca=6', undefined, 'inspetor')).total, 1);
  assert.equal((await c.ok('GET', '/autorizacoes/ativas?turma=1', undefined, 'inspetor')).total, 0);
  assert.equal((await c.ok('GET', '/autorizacoes/ativas?busca=%25', undefined, 'inspetor')).total, 0);
  assert.equal((await c.ok('GET', '/autorizacoes', undefined, 'professor2')).total, 0);
});

test('inspetor inicia e fecha a autorização, com horário exato de retorno e histórico persistente', async t => {
  const c = await setup(t);
  const record = await c.create();
  assert.equal((await c.request('PATCH', `/autorizacoes/${record.id}/saida`, {}, 'professor')).status, 403);
  const started = await c.ok('PATCH', `/autorizacoes/${record.id}/saida`, {}, 'inspetor');
  assert.equal(started.autorizacao.status, 'EM_ANDAMENTO');
  assert.equal(started.autorizacao.saida_em, c.clock.now);
  c.clock.now += 23_456;
  const returned = await c.ok('PATCH', `/autorizacoes/${record.id}/retorno`, {}, 'inspetor');
  assert.equal(returned.autorizacao.status, 'FINALIZADA');
  assert.equal(returned.autorizacao.retorno_em - returned.autorizacao.saida_em, 23_456);
  assert.equal((await c.request('PATCH', `/autorizacoes/${record.id}/retorno`, {}, 'inspetor')).status, 409);
  assert.equal((await c.ok('GET', '/autorizacoes/ativas', undefined, 'inspetor')).total, 0);
  await c.reopen();
  const history = await c.ok('GET', '/autorizacoes?status=FINALIZADA', undefined, 'inspetor');
  assert.equal(history.total, 1);
  assert.equal(history.autorizacoes[0].retorno_em, c.clock.now);
});

test('autorizações pendentes expiram e alunos fora da sala continuam visíveis com alertas', async t => {
  const c = await setup(t);
  const record = await c.create(9, 2);
  const pending = await c.create(10, 3);
  await c.ok('PATCH', `/autorizacoes/${record.id}/saida`, {}, 'inspetor');
  c.clock.now += 600_000;
  let list = await c.ok('GET', '/autorizacoes/ativas', undefined, 'inspetor');
  assert.equal(list.total, 1);
  assert.equal(list.autorizacoes[0].alerta, 'ATENCAO');
  c.clock.now += 300_000;
  list = await c.ok('GET', '/autorizacoes/ativas', undefined, 'inspetor');
  assert.equal(list.autorizacoes[0].alerta, 'CRITICO');
  assert.equal(list.autorizacoes[0].status, 'EM_ANDAMENTO');
  const history = await c.ok('GET', '/autorizacoes?status=EXPIRADA', undefined, 'pedagogia');
  assert.equal(history.autorizacoes[0].id, pending.id);
});

test('recreio alternado usa a turma, o dia da semana e os limites exatos de início e fim', async t => {
  const c = await setup(t);
  const earlier = await c.create(11, 2);
  const created = await c.ok('POST', '/intervalos', { turma_id: 3, dia_semana: 1, inicio: '09:40', fim: '10:00' }, 'pedagogia', 201);
  c.clock.now = Date.parse('2026-11-23T12:40:00Z');
  const blocked = await c.request('POST', '/autorizacoes', { aluno_id: 9, destino_id: 1 }, 'professor');
  assert.equal(blocked.status, 409);
  assert.match(blocked.data.erro, /recreio/);
  assert.equal((await c.request('PATCH', `/autorizacoes/${earlier.id}/saida`, {}, 'inspetor')).status, 409);
  await c.ok('POST', '/autorizacoes', { aluno_id: 8, destino_id: 2 }, 'professor2', 201);
  c.clock.now = Date.parse('2026-11-23T13:00:00Z');
  await c.create(9, 1);
  await c.ok('DELETE', `/intervalos/${created.id}`, undefined, 'pedagogia', 204);
  assert.equal((await c.request('DELETE', `/intervalos/${created.id}`, undefined, 'pedagogia')).status, 404);
});

test('limite simultâneo é atômico e uma autorização pendente já reserva a vaga', async t => {
  const c = await setup(t);
  const results = await Promise.all([9, 10].map(aluno_id => c.request('POST', '/autorizacoes', { aluno_id, destino_id: 1 }, 'professor')));
  assert.deepEqual(results.map(result => result.status).sort(), [201, 409]);
  assert.equal(c.app.db.prepare('SELECT count(*) total FROM autorizacoes').get().total, 1);
  c.clock.now += 300_000;
  await c.create(10);
  assert.equal(c.app.db.prepare("SELECT count(*) total FROM autorizacoes WHERE status = 'EXPIRADA'").get().total, 1);
});

test('outro destino exige descrição e os quatro destinos são suportados', async t => {
  const c = await setup(t);
  assert.equal((await c.request('POST', '/autorizacoes', { aluno_id: 9, destino_id: 4 }, 'professor')).status, 400);
  const record = await c.create(9, 4, 'Laboratório de informática');
  assert.equal(record.detalhe_destino, 'Laboratório de informática');
  assert.equal((await c.request('POST', '/autorizacoes', { aluno_id: 9, destino_id: 2 }, 'professor')).status, 409);
  const catalogs = await c.ok('GET', '/catalogos', undefined, 'professor');
  assert.deepEqual(catalogs.destinos.map(value => value.codigo), ['BANHEIRO', 'BIBLIOTECA', 'PEDAGOGICO', 'OUTRO']);
});

test('histórico tem paginação e filtros validados, sem expor hashes de senha', async t => {
  const c = await setup(t, true);
  const page = await c.ok('GET', '/autorizacoes?pagina=2&limite=2', undefined, 'pedagogia');
  assert.equal(page.autorizacoes.length, 2);
  assert.equal(page.total, 6);
  assert.equal((await c.request('GET', '/autorizacoes?status=INVALIDO', undefined, 'pedagogia')).status, 400);
  assert.equal((await c.request('GET', '/autorizacoes?de=2000&ate=1000', undefined, 'pedagogia')).status, 400);
  assert.equal((await c.request('GET', '/autorizacoes?pagina=-1', undefined, 'pedagogia')).status, 400);
  assert.equal((await c.request('GET', '/autorizacoes?limite=9999', undefined, 'pedagogia')).status, 400);
  const session = await c.ok('GET', '/sessao', undefined, 'pedagogia');
  assert.equal(JSON.stringify(session).includes('senha_hash'), false);
});

test('chaves estrangeiras e validação de intervalos preservam a consistência do banco', async t => {
  const c = await setup(t);
  assert.throws(() => c.app.db.prepare("INSERT INTO alunos VALUES (99, 'Aluno', 'QA99', 999, 1)").run());
  assert.equal((await c.request('POST', '/intervalos', { turma_id: 3, dia_semana: 1, inicio: '10:00', fim: '09:40' }, 'pedagogia')).status, 400);
  assert.equal((await c.request('POST', '/intervalos', { turma_id: 3, dia_semana: 9, inicio: '09:40', fim: '10:00' }, 'pedagogia')).status, 400);
  assert.equal((await c.request('POST', '/intervalos', { turma_id: 999, dia_semana: 1, inicio: '09:40', fim: '10:00' }, 'pedagogia')).status, 404);
  assert.equal((await c.request('POST', '/intervalos', { turma_id: 3, dia_semana: 1, inicio: '09:40', fim: '10:00' }, 'professor')).status, 403);
  assert.deepEqual(c.app.db.prepare('PRAGMA foreign_key_check').all(), []);
});
