import { DatabaseSync } from 'node:sqlite';
import { mkdirSync, readFileSync } from 'node:fs';
import { dirname } from 'node:path';

export function normalize(value) {
  return String(value).normalize('NFD').replace(/\p{M}/gu, '').toLocaleLowerCase('pt-BR').trim();
}

export function openDatabase(filename = ':memory:') {
  if (filename !== ':memory:') mkdirSync(dirname(filename), { recursive: true });
  const db = new DatabaseSync(filename, { enableForeignKeyConstraints: true });
  db.exec('PRAGMA busy_timeout = 5000; PRAGMA journal_mode = WAL;');
  db.function('normalizar', { deterministic: true }, normalize);
  db.exec(readFileSync(new URL('../sql/schema.sql', import.meta.url), 'utf8'));
  return db;
}

export function transaction(db, operation) {
  db.exec('BEGIN IMMEDIATE');
  try {
    const result = operation();
    db.exec('COMMIT');
    return result;
  } catch (error) {
    db.exec('ROLLBACK');
    throw error;
  }
}

export function seedDatabase(db) {
  if (db.prepare('SELECT count(*) AS total FROM usuarios').get().total !== 0) return false;
  transaction(db, () => db.exec(readFileSync(new URL('../sql/seed.sql', import.meta.url), 'utf8')));
  return true;
}
