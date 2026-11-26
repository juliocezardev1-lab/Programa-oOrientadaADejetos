import { pbkdf2Sync, randomBytes, timingSafeEqual } from 'node:crypto';
import { ApiError } from './errors.js';

export class AuthService {
  constructor(db, clock = Date.now) {
    this.db = db;
    this.clock = clock;
    this.sessions = new Map();
    this.attempts = new Map();
  }

  login(body, address) {
    const now = this.clock();
    for (const [key, value] of this.attempts) if (value.until <= now) this.attempts.delete(key);
    const attempts = this.attempts.get(address) || { total: 0, until: now + 60_000 };
    if (++attempts.total > 10) throw new ApiError(429, 'Aguarde um minuto antes de tentar novamente.');
    this.attempts.set(address, attempts);
    if (typeof body.login !== 'string' || body.login.length > 80 || typeof body.senha !== 'string' || body.senha.length > 128) {
      throw new ApiError(400, 'Informe login e senha válidos.');
    }
    const user = this.db.prepare('SELECT * FROM usuarios WHERE login = ? AND ativo = 1').get(body.login.trim().toLowerCase());
    const salt = user?.senha_salt || '00000000000000000000000000000000';
    const expected = user?.senha_hash || '0'.repeat(64);
    const actual = pbkdf2Sync(body.senha, Buffer.from(salt, 'hex'), 210_000, 32, 'sha256');
    if (!timingSafeEqual(actual, Buffer.from(expected, 'hex')) || !user) throw new ApiError(401, 'Login ou senha inválidos.');
    for (const [token, session] of this.sessions) if (session.until <= now) this.sessions.delete(token);
    const token = randomBytes(32).toString('hex');
    this.sessions.set(token, { id: user.id, until: now + 8 * 60 * 60_000 });
    return { token, user: this.publicUser(user) };
  }

  authenticate(token) {
    const session = this.sessions.get(token);
    if (!session || session.until <= this.clock()) {
      this.sessions.delete(token);
      throw new ApiError(401, 'Entre novamente para continuar.');
    }
    const user = this.db.prepare('SELECT * FROM usuarios WHERE id = ? AND ativo = 1').get(session.id);
    if (!user) throw new ApiError(401, 'Acesso indisponível.');
    return this.publicUser(user);
  }

  publicUser(user) { return { id: user.id, nome: user.nome, perfil: user.perfil }; }
  logout(token) { this.sessions.delete(token); }
}
