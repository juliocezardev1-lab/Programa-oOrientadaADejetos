CREATE TABLE turmas (
    id INTEGER PRIMARY KEY,
    nome VARCHAR(20) NOT NULL UNIQUE
);

CREATE TABLE usuarios (
    id INTEGER PRIMARY KEY,
    nome VARCHAR(120) NOT NULL,
    perfil VARCHAR(20) NOT NULL,
    CONSTRAINT ck_usuarios_perfil
        CHECK (perfil IN ('PROFESSOR', 'INSPETOR'))
);

CREATE TABLE alunos (
    id INTEGER PRIMARY KEY,
    nome VARCHAR(120) NOT NULL,
    turma_id INTEGER NOT NULL,
    CONSTRAINT fk_alunos_turma
        FOREIGN KEY (turma_id) REFERENCES turmas(id)
);

CREATE TABLE autorizacoes (
    id INTEGER PRIMARY KEY,
    aluno_id INTEGER NOT NULL,
    professor_id INTEGER NOT NULL,
    destino VARCHAR(30) NOT NULL,
    horario_saida TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    horario_retorno TIMESTAMP NULL,
    status VARCHAR(12) NOT NULL DEFAULT 'ATIVA',
    CONSTRAINT fk_autorizacoes_aluno
        FOREIGN KEY (aluno_id) REFERENCES alunos(id),
    CONSTRAINT fk_autorizacoes_professor
        FOREIGN KEY (professor_id) REFERENCES usuarios(id),
    CONSTRAINT ck_autorizacoes_destino
        CHECK (destino IN (
            'Banheiro', 'Biblioteca', 'Setor Pedagógico', 'Outro'
        )),
    CONSTRAINT ck_autorizacoes_status
        CHECK (status IN ('ATIVA', 'CONCLUIDA', 'EXPIRADA')),
    CONSTRAINT ck_autorizacoes_horarios
        CHECK (
            horario_retorno IS NULL
            OR horario_retorno >= horario_saida
        ),
    CONSTRAINT ck_autorizacoes_estado_retorno
        CHECK (
            (status = 'CONCLUIDA' AND horario_retorno IS NOT NULL)
            OR (
                status IN ('ATIVA', 'EXPIRADA')
                AND horario_retorno IS NULL
            )
        )
);
