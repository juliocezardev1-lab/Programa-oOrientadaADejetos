# Autorizações de saída — MVP das etapas 2 e 3

Projeto limitado às orientações técnicas do PDF `TEXTO_INSTRUÇÃO_FASES_AUTORIZA_CESF_3DS.pdf`: backend Node.js, banco relacional e painel de consulta do inspetor. O estudante não precisa portar celular. A identificação visual existente foi mantida.

## Executar

1. Instale o **Node.js 24 ou superior**.
2. Extraia o ZIP e abra o terminal dentro de `Projeto_Requisitos_PDF`.
3. Execute:

```sh
npm start
```

Abra **http://127.0.0.1:3000** no navegador. Não há dependências externas para instalar. O SQLite é fornecido pelo próprio Node.js.

Na primeira execução, o servidor cria `data/autorizacoes.sqlite` e aplica os scripts SQL automaticamente. Os dados permanecem após reiniciar. Encerre com `Ctrl+C`. O seed também pode ser executado com `npm run seed`; ele não duplica registros quando já existem usuários.

As variáveis opcionais `HOST`, `PORT` e `DB_PATH` permitem mudar o endereço de escuta, a porta e o arquivo do banco. O padrão atende apenas neste computador. Para demonstração em rede local, configure `HOST=0.0.0.0` no ambiente e acesse o endereço do servidor nos demais dispositivos. Esta entrega é um MVP local com contas fictícias; publicação com dados reais requer configuração de HTTPS e credenciais próprias.

## Contas para demonstração

**Senha de todas as contas: `Teste123!2026`**

| Login | Perfil | Acesso |
| --- | --- | --- |
| `professor` | Professora Ana Exemplo | Emite para 3º DS A e 6º A; consulta as próprias autorizações |
| `professor2` | Professor Bruno Exemplo | Emite para 3º DS B; consulta as próprias autorizações |
| `inspetor` | Inspetor | Busca saídas, valida a saída e registra o retorno |
| `pedagogia` | Equipe pedagógica | Consulta todas, registra movimentações e configura recreios |

O seed inclui 3 turmas, 12 alunos fictícios, os 4 destinos e 6 autorizações com os quatro estados. Há alunos ausentes há aproximadamente 6, 12 e 18 minutos, para demonstrar os destaques de tempo.

## Fluxo e regras

1. O professor entra, abre **Nova autorização**, seleciona aluno e destino e emite a ficha. Professor e turma são obtidos do cadastro; data e horários vêm do servidor.
2. A autorização começa **PENDENTE**. O inspetor entra diretamente em **Saídas Ativas** e busca por nome, matrícula ou turma, com atualização automática a cada 5 segundos.
3. **Validar saída** registra o horário exato e muda para **EM_ANDAMENTO**. O cronômetro destaca amarelo a partir de 10 minutos e vermelho a partir de 15 minutos.
4. **Registrar retorno** grava o horário exato e muda para **FINALIZADA**. O registro continua disponível no **Histórico**, com filtros e paginação.
5. Uma ficha pendente sem validação expira após 5 minutos e fica **EXPIRADA**. A expiração é aplicada nas consultas e movimentações da API. Uma saída em andamento permanece visível até o retorno, mesmo com tempo excedido.

Os destinos são **Banheiro**, **Biblioteca**, **Setor pedagógico** e **Outro**. Outro exige descrição. Cada aluno pode ter uma única autorização em aberto. O padrão é **1 autorização de banheiro por turma**, contando pendentes e em andamento, inclusive entre professores diferentes. Transações e restrições no banco evitam ultrapassar o limite por requisições simultâneas.

Os padrões de 1 vaga, validade de 5 minutos e alertas de 10/15 minutos são parâmetros de demonstração na tabela `configuracoes`. O limite permite valores 1 ou 2. A validade de uma ficha pendente é diferente do tempo de permanência fora de sala; o retorno pode ser registrado assim que o aluno voltar.

**Configure os recreios reais antes de usar na escola.** Os dois horários iniciais são fictícios: segunda-feira, 09:40–10:00 para 3º DS A e 10:00–10:20 para 3º DS B. Entre como `pedagogia`, abra **Recreios**, remova os exemplos e cadastre os horários por turma ou para todas. O backend bloqueia tanto a emissão quanto a validação de saída durante o intervalo. Usa `America/Sao_Paulo`, com início incluído e fim excluído. O retorno continua permitido.

## Banco e organização

- `sql/schema.sql`: tabelas, chaves estrangeiras, índices e restrições.
- `sql/seed.sql`: povoamento de demonstração, com senhas em hash.
- `src/routes.js`: rotas e verbos HTTP.
- `src/controllers/`: adaptação das requisições e respostas.
- `src/services/`: autenticação, permissões e regras de negócio.
- `src/models/`: consultas e persistência das autorizações.
- `src/database.js`: conexão SQLite, transações e inicialização.
- `public/`: painel web responsivo, servido pelo Node.js.
- `test/api.test.js`: testes automatizados da API e do banco.

Entidades relacionais: `usuarios`, `turmas`, `professor_turmas`, `alunos`, `destinos`, `intervalos`, `configuracoes` e `autorizacoes`. As autorizações preservam aluno, turma, professor, destino, estado e horários. São utilizadas chaves estrangeiras e consultas parametrizadas. As senhas usam PBKDF2; a sessão tem cookie HttpOnly e validade de 8 horas.

## API

As rotas usam a sessão obtida em `POST /sessao`. Corpo JSON; datas retornadas como milissegundos desde a época Unix.

| Método | Caminho | Resultado |
| --- | --- | --- |
| POST | `/sessao` | Login com `login` e `senha`; 200 e cookie de sessão |
| GET | `/sessao` | Usuário autenticado; 200 |
| DELETE | `/sessao` | Encerra sessão; 204 |
| GET | `/catalogos` | Alunos, turmas e destinos permitidos; 200 |
| GET | `/autorizacoes/ativas` | Pendentes e em andamento; 200 |
| GET | `/autorizacoes` | Histórico; 200 |
| POST | `/autorizacoes` | Emite ficha; 201 |
| PATCH | `/autorizacoes/:id/saida` | Valida saída; 200 |
| PATCH | `/autorizacoes/:id/retorno` | Registra retorno; 200 |
| GET | `/intervalos` | Lista recreios; 200 |
| POST | `/intervalos` | Cadastra recreio; 201 |
| DELETE | `/intervalos/:id` | Remove recreio; 204 |

Para emitir: `{"aluno_id":9,"destino_id":1}`. Para Outro, inclua `detalhe_destino`. As movimentações PATCH aceitam `{}`. Para cadastrar um recreio: `{"turma_id":3,"dia_semana":2,"inicio":"09:40","fim":"10:00"}`; use `turma_id:null` para todas as turmas, e dias de 1 (segunda) a 7 (domingo).

Filtros das autorizações: `busca`, `turma`, `status`, `de`, `ate`, `pagina` e `limite` (até 100). `de` e `ate` são timestamps em milissegundos. Exemplos de erros: 400 para dados inválidos, 401 sem sessão, 403 sem permissão, 404 inexistente, 405 método incorreto e 409 para conflito de regras ou estado. Os perfis são verificados no servidor.

## Testes

```sh
npm test
```

São 10 cenários automatizados: seed e chaves estrangeiras; autenticação e permissões; busca e privacidade entre professores; ciclo de saída/retorno e persistência após reabrir o banco; expiração e alertas; recreio alternado; limite simultâneo com requisições concorrentes; quatro destinos; histórico e paginação; validação de horários e relacionamentos. Os testes usam bancos temporários e não alteram os dados da demonstração.

O painel também foi conferido em navegador: emissão pelo professor, consulta pelo inspetor, saída, retorno imediato, histórico, cadastro/remoção de recreios e layout de 360 px.
