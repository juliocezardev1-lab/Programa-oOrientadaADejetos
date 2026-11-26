import { normalize, transaction } from '../database.js';
import { AuthorizationModel } from '../models/authorization-model.js';
import { ApiError, positiveInteger, requireRole } from './errors.js';

const statuses = new Set(['PENDENTE', 'EM_ANDAMENTO', 'FINALIZADA', 'EXPIRADA']);
const localClock = new Intl.DateTimeFormat('en-US', {
  timeZone: 'America/Sao_Paulo', weekday: 'short', hour: '2-digit', minute: '2-digit', hourCycle: 'h23',
});
const weekdays = { Mon: 1, Tue: 2, Wed: 3, Thu: 4, Fri: 5, Sat: 6, Sun: 7 };

export class AuthorizationService {
  constructor(db, clock = Date.now) {
    this.db = db;
    this.clock = clock;
    this.model = new AuthorizationModel(db);
  }

  settings() { return this.db.prepare('SELECT * FROM configuracoes WHERE id = 1').get(); }

  checkBreak(classId, now) {
    const parts = Object.fromEntries(localClock.formatToParts(new Date(now)).map(part => [part.type, part.value]));
    const minute = Number(parts.hour) * 60 + Number(parts.minute);
    const blocked = this.db.prepare(`SELECT id FROM intervalos
      WHERE (turma_id IS NULL OR turma_id = ?) AND dia_semana = ?
      AND inicio_minutos <= ? AND fim_minutos > ?`).get(classId, weekdays[parts.weekday], minute, minute);
    if (blocked) throw new ApiError(409, 'Saída bloqueada durante o recreio desta turma.');
  }

  present(record, now, rules = this.settings()) {
    const elapsed = record.status === 'EM_ANDAMENTO' ? Math.max(0, now - record.saida_em) : 0;
    const alert = elapsed >= rules.critico_minutos * 60_000 ? 'CRITICO' : elapsed >= rules.alerta_minutos * 60_000 ? 'ATENCAO' : 'NORMAL';
    return { ...record, tempo_fora_ms: elapsed, alerta: alert };
  }

  filters(query) {
    function integer(key, fallback, max) {
      const raw = query.get(key);
      if (raw === null || raw === '') return fallback;
      if (!/^\d+$/.test(raw)) throw new ApiError(400, `Filtro ${key} inválido.`);
      const value = Number(raw);
      if (!Number.isSafeInteger(value) || value < 1 || value > max) throw new ApiError(400, `Filtro ${key} inválido.`);
      return value;
    }
    const result = {
      busca: normalize(query.get('busca') || ''), turma: integer('turma', null, Number.MAX_SAFE_INTEGER),
      status: query.get('status') || '', pagina: integer('pagina', 1, 1_000_000), limite: integer('limite', 50, 100),
    };
    if (result.busca.length > 100 || result.status && !statuses.has(result.status)) throw new ApiError(400, 'Filtro de busca inválido.');
    for (const key of ['de', 'ate']) {
      if (!query.has(key) || query.get(key) === '') continue;
      const value = Number(query.get(key));
      if (!/^\d+$/.test(query.get(key)) || !Number.isSafeInteger(value) || value < 0) throw new ApiError(400, 'Período de consulta inválido.');
      result[key] = value;
    }
    if (result.de !== undefined && result.ate !== undefined && result.ate < result.de) throw new ApiError(400, 'Período de consulta inválido.');
    return result;
  }

  list(user, query, active = false) {
    const now = this.clock();
    this.model.expire(now);
    const filters = this.filters(query);
    const result = this.model.list(user, filters, active);
    const rules = this.settings();
    return {
      autorizacoes: result.records.map(record => this.present(record, now, rules)), total: result.total,
      pagina: filters.pagina, limite: filters.limite, agora: now,
      limites: { alerta_minutos: rules.alerta_minutos, critico_minutos: rules.critico_minutos },
    };
  }

  create(user, body) {
    requireRole(user, 'PROFESSOR');
    const studentId = positiveInteger(body.aluno_id, 'Aluno');
    const destinationId = positiveInteger(body.destino_id, 'Destino');
    return transaction(this.db, () => {
      const now = this.clock();
      this.model.expire(now);
      const student = this.db.prepare('SELECT * FROM alunos WHERE id = ?').get(studentId);
      if (!student) throw new ApiError(404, 'Aluno não encontrado.');
      if (!student.ativo) throw new ApiError(409, 'Aluno desativado.');
      const assignment = this.db.prepare('SELECT 1 FROM professor_turmas WHERE professor_id = ? AND turma_id = ?').get(user.id, student.turma_id);
      if (!assignment) throw new ApiError(403, 'O professor não está vinculado à turma deste aluno.');
      const destination = this.db.prepare('SELECT * FROM destinos WHERE id = ?').get(destinationId);
      if (!destination) throw new ApiError(404, 'Destino não encontrado.');
      const detail = typeof body.detalhe_destino === 'string' ? body.detalhe_destino.trim() : '';
      if (destination.codigo === 'OUTRO' && (detail.length < 3 || detail.length > 120 || /[\u0000-\u001f]/.test(detail))) {
        throw new ApiError(400, 'Descreva o outro destino com 3 a 120 caracteres.');
      }
      this.checkBreak(student.turma_id, now);
      const open = this.db.prepare("SELECT id FROM autorizacoes WHERE aluno_id = ? AND status IN ('PENDENTE', 'EM_ANDAMENTO')").get(student.id);
      if (open) throw new ApiError(409, 'O aluno já tem uma autorização em aberto.');
      const rules = this.settings();
      if (destination.codigo === 'BANHEIRO') {
        const current = this.db.prepare(`SELECT count(*) AS total FROM autorizacoes a JOIN destinos d ON d.id = a.destino_id
          WHERE a.turma_id = ? AND d.codigo = 'BANHEIRO' AND a.status IN ('PENDENTE', 'EM_ANDAMENTO')`).get(student.turma_id).total;
        if (current >= rules.limite_banheiro_turma) throw new ApiError(409, 'Limite simultâneo de banheiro desta turma atingido.');
      }
      return this.present(this.model.create(user, student, destination, destination.codigo === 'OUTRO' ? detail : '', now,
        now + rules.validade_minutos * 60_000), now, rules);
    });
  }

  move(user, id, returning) {
    requireRole(user, 'INSPETOR', 'PEDAGOGIA');
    positiveInteger(id, 'Autorização');
    return transaction(this.db, () => {
      const now = this.clock();
      this.model.expire(now);
      const authorization = this.model.get(id);
      if (!authorization) throw new ApiError(404, 'Autorização não encontrada.');
      const expected = returning ? 'EM_ANDAMENTO' : 'PENDENTE';
      if (authorization.status !== expected) throw new ApiError(409, 'A autorização já mudou de estado. Atualize o painel.');
      if (!returning) this.checkBreak(authorization.turma_id, now);
      const result = returning ? this.model.finish(id, now) : this.model.start(id, now);
      return this.present(result, now);
    });
  }

  catalogs(user) {
    const classes = user.perfil === 'PROFESSOR'
      ? this.db.prepare('SELECT t.* FROM turmas t JOIN professor_turmas p ON p.turma_id = t.id WHERE p.professor_id = ? ORDER BY t.nome').all(user.id)
      : this.db.prepare('SELECT * FROM turmas ORDER BY nome').all();
    const students = user.perfil === 'PROFESSOR'
      ? this.db.prepare(`SELECT a.id, a.nome, a.matricula, a.turma_id, t.nome AS turma FROM alunos a JOIN turmas t ON t.id = a.turma_id
          JOIN professor_turmas p ON p.turma_id = a.turma_id WHERE p.professor_id = ? AND a.ativo = 1 ORDER BY a.nome`).all(user.id)
      : [];
    return { turmas: classes, alunos: students, destinos: this.db.prepare('SELECT * FROM destinos ORDER BY id').all() };
  }

  intervals() {
    return this.db.prepare(`SELECT i.*, coalesce(t.nome, 'Todas as turmas') AS turma
      FROM intervalos i LEFT JOIN turmas t ON t.id = i.turma_id ORDER BY dia_semana, inicio_minutos`).all();
  }

  createInterval(user, body) {
    requireRole(user, 'PEDAGOGIA');
    const classId = body.turma_id === null ? null : positiveInteger(body.turma_id, 'Turma');
    const day = positiveInteger(body.dia_semana, 'Dia da semana');
    if (day > 7) throw new ApiError(400, 'O dia da semana deve estar entre 1 e 7.');
    const time = value => {
      if (typeof value !== 'string' || !/^(?:[01]\d|2[0-3]):[0-5]\d$/.test(value)) throw new ApiError(400, 'Use horários no formato HH:mm.');
      return Number(value.slice(0, 2)) * 60 + Number(value.slice(3));
    };
    const start = time(body.inicio), end = time(body.fim);
    if (end <= start) throw new ApiError(400, 'O fim deve ser posterior ao início, no mesmo dia.');
    if (classId !== null && !this.db.prepare('SELECT id FROM turmas WHERE id = ?').get(classId)) throw new ApiError(404, 'Turma não encontrada.');
    const duplicate = this.db.prepare('SELECT id FROM intervalos WHERE turma_id IS ? AND dia_semana = ? AND inicio_minutos = ? AND fim_minutos = ?').get(classId, day, start, end);
    if (duplicate) throw new ApiError(409, 'Este intervalo já está cadastrado.');
    const result = this.db.prepare('INSERT INTO intervalos (turma_id, dia_semana, inicio_minutos, fim_minutos) VALUES (?, ?, ?, ?)').run(classId, day, start, end);
    return { id: Number(result.lastInsertRowid) };
  }

  deleteInterval(user, id) {
    requireRole(user, 'PEDAGOGIA');
    positiveInteger(id, 'Intervalo');
    const result = this.db.prepare('DELETE FROM intervalos WHERE id = ?').run(id);
    if (result.changes === 0) throw new ApiError(404, 'Intervalo não encontrado.');
  }
}
