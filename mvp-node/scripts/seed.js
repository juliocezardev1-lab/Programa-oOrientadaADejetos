import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { openDatabase, seedDatabase } from '../src/database.js';

const fallback = fileURLToPath(new URL('../data/autorizacoes.sqlite', import.meta.url));
const db = openDatabase(resolve(process.env.DB_PATH || fallback));
try {
  console.log(seedDatabase(db) ? 'Seed criado com 3 turmas, 12 alunos, 4 usuários e 6 autorizações fictícias.' : 'A base já está povoada. Os cadastros foram preservados.');
} finally { db.close(); }
