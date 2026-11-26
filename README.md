# Programação Orientada a Dejetos 💩

Sistema de autorizações de saída de sala do Colégio Estadual Sagrada Família, em Campo Largo. O projeto reúne o aplicativo Android e as entregas de banco de dados e backend do AUTORIZA_CESF.

## Organização

| Pasta | Conteúdo |
| --- | --- |
| [android](android/) | Aplicativo Android em Java, núcleo de regras, servidor Java, Gradle Wrapper e testes da versão 1.2.1. |
| [mvp-node](mvp-node/) | MVP web em Node.js e SQLite: painel do inspetor, autorizações, histórico, recreios e testes. |
| [fase2-banco](fase2-banco/) | Entrega da Fase 2: schema.sql, seed.sql e queries.sql. |

Os módulos têm modelos e bases próprios. O aplicativo Android usa sua API Java e armazenamento local/compartilhado; o MVP Node.js usa SQLite. Os scripts da Fase 2 seguem a especificação própria dessa entrega. Eles estão reunidos para consulta e evolução do projeto e não constituem uma única base integrada.

## Aplicativo Android

Abra a pasta `android` no Android Studio. Requisitos do projeto: Java 17, SDK 35, Android Gradle Plugin 8.7.3 e Gradle 8.9. O app exige Android 11 ou superior.

```sh
cd android
./gradlew :app:assembleDebug
./gradlew :server:integrationTest
```

No Windows, use `gradlew.bat` nos mesmos comandos. O APK gerado fica em `app/build/outputs/apk/debug/app-debug.apk`. Uma cópia do APK de teste da versão arquivada está em [android/Instalar](android/Instalar/).

No modo de teste do aplicativo, o login é `adm` e a senha é `SagradaTeste#2026`. Selecione **Modo de conexão → Usar modo de teste** antes de entrar. O acesso de estudante abre a ficha diretamente. O [README do Android](android/README.md) descreve o cadastro, a biometria, o NFC e a configuração do servidor Java.

A chave em `android/assinatura-teste/` é uma chave de assinatura exclusivamente de teste já incluída no projeto, com senha de demonstração. Ela permite reproduzir a assinatura de teste; para distribuição institucional deve ser substituída por uma chave própria, guardada fora do repositório.

## MVP Node.js

Requer Node.js 24 ou superior. Não há dependências externas para instalar.

```sh
cd mvp-node
npm start
```

Abra http://127.0.0.1:3000. A primeira execução cria `data/autorizacoes.sqlite` e aplica o seed. O banco permanece após reiniciar.

| Login | Perfil |
| --- | --- |
| professor | Professor das turmas 3º DS A e 6º A |
| professor2 | Professor da turma 3º DS B |
| inspetor | Consulta, validação de saída e retorno |
| pedagogia | Consulta geral e configuração dos recreios |

Senha de demonstração de todas as contas: `Teste123!2026`. Os alunos e os horários de recreio iniciais são fictícios. Ajuste os intervalos no painel antes do uso na escola.

```sh
npm test
```

O [README do MVP](mvp-node/README.md) detalha as rotas, os quatro estados, o limite por turma e os alertas de tempo.

## Fase 2 - Banco de dados

A pasta [fase2-banco](fase2-banco/) contém exatamente os três arquivos SQL pedidos nessa etapa:

1. `schema.sql`: tabelas, chaves primárias e estrangeiras, tipos e restrições.
2. `seed.sql`: 2 turmas, 2 professores, 1 inspetor, 6 alunos e 4 autorizações fictícias.
3. `queries.sql`: saídas ATIVAS e histórico completo, usando INNER JOIN e nomes das entidades.

Execute a estrutura, depois o seed e por último as consultas em um banco de testes vazio. Os estados dessa especificação são `ATIVA`, `CONCLUIDA` e `EXPIRADA`. Para enviar a Fase 2 ao professor, compacte somente esses três arquivos na raiz do ZIP.

## Verificação

O MVP inclui 10 cenários automatizados em `mvp-node/test/api.test.js`. O Android inclui verificações de regras e fluxo em `android/server/src/test/`. Os scripts da Fase 2 foram executados em SQLite com verificação de chaves estrangeiras e das duas consultas.

Os dados de demonstração são fictícios. Os testes em software não substituem a validação dos sensores biométricos e NFC em um aparelho Android físico.
