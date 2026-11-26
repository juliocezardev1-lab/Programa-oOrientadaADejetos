-- Dados fictícios para demonstração e testes.
-- Contas professor, professor2, inspetor e pedagogia. Senha de demonstração Teste123!2026.
-- Os intervalos abaixo são exemplos. Cadastre os horários reais no painel de recreio.
INSERT INTO turmas VALUES (1, '3º DS A'), (2, '3º DS B'), (3, '6º A');
INSERT INTO usuarios VALUES (1, 'Professora Ana Exemplo', 'professor', 'PROFESSOR', '7064662d6d76702d64656d6f2d303031', '03967bd5091d10c277b7cf86840a312199ae62f917763d9967542eb4ae1ad64e', 1);
INSERT INTO usuarios VALUES (2, 'Professor Bruno Exemplo', 'professor2', 'PROFESSOR', '7064662d6d76702d64656d6f2d303031', '03967bd5091d10c277b7cf86840a312199ae62f917763d9967542eb4ae1ad64e', 1);
INSERT INTO usuarios VALUES (3, 'Inspetor Exemplo', 'inspetor', 'INSPETOR', '7064662d6d76702d64656d6f2d303031', '03967bd5091d10c277b7cf86840a312199ae62f917763d9967542eb4ae1ad64e', 1);
INSERT INTO usuarios VALUES (4, 'Equipe Pedagógica Exemplo', 'pedagogia', 'PEDAGOGIA', '7064662d6d76702d64656d6f2d303031', '03967bd5091d10c277b7cf86840a312199ae62f917763d9967542eb4ae1ad64e', 1);
INSERT INTO professor_turmas VALUES (1, 1), (1, 3), (2, 2);
INSERT INTO alunos VALUES (1, 'Ana Exemplo', 'DEMO001', 1, 1);
INSERT INTO alunos VALUES (2, 'Bruno Exemplo', 'DEMO002', 1, 1);
INSERT INTO alunos VALUES (3, 'Carla Exemplo', 'DEMO003', 1, 1);
INSERT INTO alunos VALUES (4, 'Diego Exemplo', 'DEMO004', 1, 1);
INSERT INTO alunos VALUES (5, 'Elisa Exemplo', 'DEMO005', 2, 1);
INSERT INTO alunos VALUES (6, 'Felipe Exemplo', 'DEMO006', 2, 1);
INSERT INTO alunos VALUES (7, 'Gabriela Exemplo', 'DEMO007', 2, 1);
INSERT INTO alunos VALUES (8, 'Hugo Exemplo', 'DEMO008', 2, 1);
INSERT INTO alunos VALUES (9, 'Iara Exemplo', 'DEMO009', 3, 1);
INSERT INTO alunos VALUES (10, 'João Exemplo', 'DEMO010', 3, 1);
INSERT INTO alunos VALUES (11, 'Lara Exemplo', 'DEMO011', 3, 1);
INSERT INTO alunos VALUES (12, 'Marcos Exemplo', 'DEMO012', 3, 1);
INSERT INTO destinos VALUES (1, 'Banheiro', 'BANHEIRO'), (2, 'Biblioteca', 'BIBLIOTECA'), (3, 'Setor pedagógico', 'PEDAGOGICO'), (4, 'Outro', 'OUTRO');
INSERT INTO intervalos (turma_id, dia_semana, inicio_minutos, fim_minutos) VALUES (1, 1, 580, 600), (2, 1, 600, 620);
INSERT INTO autorizacoes VALUES (1, 1, 1, 1, 1, '', 'PENDENTE', (unixepoch('now') * 1000)-60000, ((unixepoch('now') * 1000)-60000)+300000, NULL, NULL);
INSERT INTO autorizacoes VALUES (2, 1, 2, 1, 2, '', 'EM_ANDAMENTO', (unixepoch('now') * 1000)-420000, ((unixepoch('now') * 1000)-420000)+300000, (unixepoch('now') * 1000)-360000, NULL);
INSERT INTO autorizacoes VALUES (3, 1, 3, 1, 1, '', 'FINALIZADA', (unixepoch('now') * 1000)-1560000, ((unixepoch('now') * 1000)-1560000)+300000, (unixepoch('now') * 1000)-1500000, (unixepoch('now') * 1000)-1200000);
INSERT INTO autorizacoes VALUES (4, 2, 5, 2, 1, '', 'EM_ANDAMENTO', (unixepoch('now') * 1000)-780000, ((unixepoch('now') * 1000)-780000)+300000, (unixepoch('now') * 1000)-720000, NULL);
INSERT INTO autorizacoes VALUES (5, 2, 6, 2, 3, '', 'EM_ANDAMENTO', (unixepoch('now') * 1000)-1140000, ((unixepoch('now') * 1000)-1140000)+300000, (unixepoch('now') * 1000)-1080000, NULL);
INSERT INTO autorizacoes VALUES (6, 2, 7, 2, 4, 'Laboratório', 'EXPIRADA', (unixepoch('now') * 1000)-2460000, ((unixepoch('now') * 1000)-2460000)+300000, NULL, NULL);
