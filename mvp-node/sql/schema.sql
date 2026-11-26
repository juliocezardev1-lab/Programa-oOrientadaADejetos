PRAGMA foreign_keys = ON;

CREATE TABLE IF NOT EXISTS usuarios (
    id INTEGER PRIMARY KEY,
    nome TEXT NOT NULL,
    login TEXT NOT NULL UNIQUE,
    perfil TEXT NOT NULL CHECK (perfil IN ('PROFESSOR', 'INSPETOR', 'PEDAGOGIA')),
    senha_salt TEXT NOT NULL,
    senha_hash TEXT NOT NULL,
    ativo INTEGER NOT NULL DEFAULT 1 CHECK (ativo IN (0, 1))
);
CREATE TABLE IF NOT EXISTS turmas (
    id INTEGER PRIMARY KEY,
    nome TEXT NOT NULL UNIQUE
);
CREATE TABLE IF NOT EXISTS professor_turmas (
    professor_id INTEGER NOT NULL REFERENCES usuarios(id),
    turma_id INTEGER NOT NULL REFERENCES turmas(id),
    PRIMARY KEY (professor_id, turma_id)
);
CREATE TABLE IF NOT EXISTS alunos (
    id INTEGER PRIMARY KEY,
    nome TEXT NOT NULL,
    matricula TEXT NOT NULL UNIQUE,
    turma_id INTEGER NOT NULL REFERENCES turmas(id),
    ativo INTEGER NOT NULL DEFAULT 1 CHECK (ativo IN (0, 1))
);
CREATE INDEX IF NOT EXISTS alunos_nome_turma ON alunos(nome, turma_id);
CREATE TABLE IF NOT EXISTS destinos (
    id INTEGER PRIMARY KEY,
    nome TEXT NOT NULL UNIQUE,
    codigo TEXT NOT NULL UNIQUE CHECK (codigo IN ('BANHEIRO', 'BIBLIOTECA', 'PEDAGOGICO', 'OUTRO'))
);
CREATE TABLE IF NOT EXISTS configuracoes (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    limite_banheiro_turma INTEGER NOT NULL DEFAULT 1 CHECK (limite_banheiro_turma BETWEEN 1 AND 2),
    alerta_minutos INTEGER NOT NULL DEFAULT 10 CHECK (alerta_minutos > 0),
    critico_minutos INTEGER NOT NULL DEFAULT 15 CHECK (critico_minutos > alerta_minutos),
    validade_minutos INTEGER NOT NULL DEFAULT 5 CHECK (validade_minutos > 0)
);
INSERT OR IGNORE INTO configuracoes VALUES (1, 1, 10, 15, 5);
CREATE TABLE IF NOT EXISTS intervalos (
    id INTEGER PRIMARY KEY,
    turma_id INTEGER REFERENCES turmas(id),
    dia_semana INTEGER NOT NULL CHECK (dia_semana BETWEEN 1 AND 7),
    inicio_minutos INTEGER NOT NULL CHECK (inicio_minutos BETWEEN 0 AND 1439),
    fim_minutos INTEGER NOT NULL CHECK (fim_minutos BETWEEN 1 AND 1440 AND fim_minutos > inicio_minutos),
    UNIQUE (turma_id, dia_semana, inicio_minutos, fim_minutos)
);
CREATE TABLE IF NOT EXISTS autorizacoes (
    id INTEGER PRIMARY KEY,
    professor_id INTEGER NOT NULL REFERENCES usuarios(id),
    aluno_id INTEGER NOT NULL REFERENCES alunos(id),
    turma_id INTEGER NOT NULL REFERENCES turmas(id),
    destino_id INTEGER NOT NULL REFERENCES destinos(id),
    detalhe_destino TEXT NOT NULL DEFAULT '',
    status TEXT NOT NULL CHECK (status IN ('PENDENTE', 'EM_ANDAMENTO', 'FINALIZADA', 'EXPIRADA')),
    criada_em INTEGER NOT NULL,
    expira_em INTEGER NOT NULL,
    saida_em INTEGER,
    retorno_em INTEGER,
    CHECK (expira_em > criada_em),
    CHECK (saida_em IS NULL OR saida_em >= criada_em),
    CHECK (retorno_em IS NULL OR retorno_em >= saida_em),
    CHECK (
        (status IN ('PENDENTE', 'EXPIRADA') AND saida_em IS NULL AND retorno_em IS NULL) OR
        (status = 'EM_ANDAMENTO' AND saida_em IS NOT NULL AND retorno_em IS NULL) OR
        (status = 'FINALIZADA' AND saida_em IS NOT NULL AND retorno_em IS NOT NULL)
    )
);
CREATE UNIQUE INDEX IF NOT EXISTS uma_autorizacao_aberta_por_aluno
ON autorizacoes(aluno_id) WHERE status IN ('PENDENTE', 'EM_ANDAMENTO');
CREATE INDEX IF NOT EXISTS autorizacoes_status_turma ON autorizacoes(status, turma_id, destino_id);
CREATE INDEX IF NOT EXISTS autorizacoes_historico ON autorizacoes(criada_em, professor_id);
