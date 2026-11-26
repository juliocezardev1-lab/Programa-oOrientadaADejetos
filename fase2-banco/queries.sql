SELECT
    a.id AS autorizacao_id,
    al.nome AS aluno,
    t.nome AS turma,
    u.nome AS professor,
    a.destino,
    a.horario_saida
FROM autorizacoes AS a
INNER JOIN alunos AS al ON al.id = a.aluno_id
INNER JOIN turmas AS t ON t.id = al.turma_id
INNER JOIN usuarios AS u ON u.id = a.professor_id
WHERE a.status = 'ATIVA'
ORDER BY a.horario_saida DESC, a.id DESC;

SELECT
    a.id AS autorizacao_id,
    al.nome AS aluno,
    t.nome AS turma,
    u.nome AS professor,
    a.destino,
    a.horario_saida,
    a.horario_retorno,
    a.status
FROM autorizacoes AS a
INNER JOIN alunos AS al ON al.id = a.aluno_id
INNER JOIN turmas AS t ON t.id = al.turma_id
INNER JOIN usuarios AS u ON u.id = a.professor_id
ORDER BY a.horario_saida DESC, a.id DESC;
