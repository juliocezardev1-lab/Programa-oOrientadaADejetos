const joined = `SELECT a.*, al.nome AS aluno, al.matricula, t.nome AS turma,
  u.nome AS professor, d.nome AS destino, d.codigo AS destino_codigo
  FROM autorizacoes a JOIN alunos al ON al.id = a.aluno_id
  JOIN turmas t ON t.id = a.turma_id JOIN usuarios u ON u.id = a.professor_id
  JOIN destinos d ON d.id = a.destino_id`;

export class AuthorizationModel {
  constructor(db) { this.db = db; }

  expire(now) {
    this.db.prepare("UPDATE autorizacoes SET status = 'EXPIRADA' WHERE status = 'PENDENTE' AND expira_em <= ?").run(now);
  }

  get(id) { return this.db.prepare(`${joined} WHERE a.id = ?`).get(id); }

  list(user, filters, active) {
    const where = [];
    const values = [];
    if (user.perfil === 'PROFESSOR') { where.push('a.professor_id = ?'); values.push(user.id); }
    if (active) where.push("a.status IN ('PENDENTE', 'EM_ANDAMENTO')");
    if (filters.status) { where.push('a.status = ?'); values.push(filters.status); }
    if (filters.turma) { where.push('a.turma_id = ?'); values.push(filters.turma); }
    if (filters.busca) {
      where.push("normalizar(al.nome || ' ' || t.nome || ' ' || al.matricula) LIKE ? ESCAPE '\\'");
      values.push('%' + filters.busca.replace(/[\\%_]/g, character => '\\' + character) + '%');
    }
    if (filters.de !== undefined) { where.push('a.criada_em >= ?'); values.push(filters.de); }
    if (filters.ate !== undefined) { where.push('a.criada_em <= ?'); values.push(filters.ate); }
    const selection = `${joined}${where.length ? ' WHERE ' + where.join(' AND ') : ''}`;
    const total = this.db.prepare(`SELECT count(*) AS total FROM (${selection})`).get(...values).total;
    const records = this.db.prepare(`${selection} ORDER BY a.criada_em DESC, a.id DESC LIMIT ? OFFSET ?`)
      .all(...values, filters.limite, (filters.pagina - 1) * filters.limite);
    return { total, records };
  }

  create(user, student, destination, detail, now, expiry) {
    const result = this.db.prepare(`INSERT INTO autorizacoes
      (professor_id, aluno_id, turma_id, destino_id, detalhe_destino, status, criada_em, expira_em)
      VALUES (?, ?, ?, ?, ?, 'PENDENTE', ?, ?)`)
      .run(user.id, student.id, student.turma_id, destination.id, detail, now, expiry);
    return this.get(Number(result.lastInsertRowid));
  }

  start(id, now) {
    this.db.prepare("UPDATE autorizacoes SET status = 'EM_ANDAMENTO', saida_em = ? WHERE id = ?").run(now, id);
    return this.get(id);
  }

  finish(id, now) {
    this.db.prepare("UPDATE autorizacoes SET status = 'FINALIZADA', retorno_em = ? WHERE id = ?").run(now, id);
    return this.get(id);
  }
}
