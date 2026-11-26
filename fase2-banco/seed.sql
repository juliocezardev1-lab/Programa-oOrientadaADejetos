INSERT INTO turmas (id, nome) VALUES
    (1, '3DS'),
    (2, '2DS');

INSERT INTO usuarios (id, nome, perfil) VALUES
    (1, 'Ana Exemplo', 'PROFESSOR'),
    (2, 'Bruno Exemplo', 'PROFESSOR'),
    (3, 'Camila Exemplo', 'INSPETOR');

INSERT INTO alunos (id, nome, turma_id) VALUES
    (1, 'Iara Exemplo', 1),
    (2, 'João Exemplo', 1),
    (3, 'Lara Exemplo', 1),
    (4, 'Marcos Exemplo', 2),
    (5, 'Carla Exemplo', 2),
    (6, 'Diego Exemplo', 2);

INSERT INTO autorizacoes (
    id, aluno_id, professor_id, destino,
    horario_saida, horario_retorno, status
) VALUES
    (
        1, 1, 1, 'Banheiro',
        CURRENT_TIMESTAMP, NULL, 'ATIVA'
    ),
    (
        2, 2, 1, 'Biblioteca',
        '2026-11-20 08:10:00', '2026-11-20 08:25:00',
        'CONCLUIDA'
    ),
    (
        3, 5, 2, 'Setor Pedagógico',
        '2026-11-20 09:05:00', '2026-11-20 09:12:00',
        'CONCLUIDA'
    ),
    (
        4, 6, 2, 'Outro',
        '2026-11-19 10:00:00', NULL, 'EXPIRADA'
    );
