# Programação Orientada a Dejetos 💩

Aplicativo nativo em Java para o Colégio Estadual Sagrada Família, de Campo Largo, Paraná. Android 11 ou superior. A versão 1.2.1 apresenta a marca Programação Orientada a Dejetos 💩 em marrom, com um ambiente de teste local, login pronto e catálogo inicial de turmas.

## Começar no ambiente de teste

1. Na tela inicial, toque em **Modo de conexão → Usar modo de teste**.
2. Entre por **Sou ADM** com o usuário `adm` e a senha inicial `SagradaTeste#2026`.
3. Abra **Gestão → Turmas, alunos e cartões**. Use **+ Aluno** para cadastrar um aluno fictício em uma das turmas disponíveis ou **+ Turma** para adicionar outra turma.
4. Para conferir o outro perfil, saia da conta e toque em **Sou professor**. Use as mesmas credenciais iniciais para acessar o perfil genérico **Professor de teste**. A ficha em **Sou estudante** abre diretamente e usa o nome, a matrícula e a turma cadastrados no teste. A equipe de apoio pode usar o acesso ADM de teste para validar a movimentação.

Os cadastros de teste ficam em uma base local separada. Use dados fictícios nesse ambiente. A biometria do professor de teste pode ser vinculada em **Conta → Minha segurança** usando a senha desse perfil.

## Turmas iniciais

| Grupo | Opções |
| --- | --- |
| Ensino Fundamental | 6A a 6D, 7A a 7D, 8A a 8D e 9A a 9D |
| Ensino Médio | 1A a 1D, 2A a 2D e 3A a 3D |
| Cursos profissionalizantes | DS (Desenvolvimento de Sistemas), FDA (Formação de Docentes) e FDB (Farmácia) |

O catálogo tem 31 opções. As novas turmas começam com turno **A definir**. Na base da escola, o ADM pode definir os turnos, vincular professores e adicionar mais turmas. Ao atualizar, o app e o servidor complementam o catálogo e conservam os cadastros existentes.

## Instalar e configurar o uso na escola

1. Instale `Instalar/PasseEscolar_Android_Teste.apk`. Para executar pelo Android Studio, abra `PasseEscolarAndroid`, sincronize o Gradle e selecione o módulo `app`.
2. Entre em **Sou ADM**. No primeiro acesso, crie o usuário, o nome e a senha do primeiro administrador. O colégio já está definido. No modo servidor, informe também o código inicial exibido no computador.
3. Em **Gestão → Professores e biometria**, cadastre os professores e a equipe de apoio com perfil **Portaria**. Cada profissional troca a senha temporária no primeiro acesso. A equipe de apoio faz essa troca entrando em **Sou ADM**, com suas próprias credenciais.
4. Em **Gestão → Turmas, alunos e cartões**, selecione uma turma predefinida ou cadastre outra. Registre os alunos com nome completo e matrícula. Vincule o professor responsável à turma para liberar a consulta da turma inteira. O professor também vê os alunos cujas fichas foram enviadas diretamente a ele.
5. No aparelho pessoal do professor, entre em **Sou professor → Conta → Minha segurança** e vincule a biometria ao perfil.
6. O estudante entra em **Sou estudante**, preenche nome completo, matrícula, turma e professor e toca em **Pedir biometria do professor**.
7. No painel do professor, abra a ficha em **Pedidos de biometria** e toque em **Autorizar com biometria**. Em vários aparelhos, todos devem estar conectados à mesma API HTTPS.
8. Na ficha do estudante, a equipe de apoio toca em **validar início** e informa suas próprias credenciais. Esse instante inicia o cronômetro.
9. Durante os cinco minutos seguintes, a conclusão fica desabilitada na tela e bloqueada pela API. Depois desse prazo, a equipe toca em **concluir ida** e confirma novamente sua identidade. O professor acompanha o tempo até essa conclusão.

## Fluxos e controle de tempo

| Acesso | Operações principais |
| --- | --- |
| Estudante | Preenche uma ficha e acompanha somente o próprio pedido através de um identificador privado guardado no aparelho. |
| Professor | Autoriza a ficha com biometria, consulta alunos e acompanha o tempo fora de sala em atualização contínua. |
| ADM | Gerencia alunos, turmas, professores, equipe de apoio, parâmetros e vínculos biométricos. |
| Equipe de apoio | Valida o início e a conclusão pela ficha do estudante. Também pode usar o leitor NFC ou o código no acesso da equipe. |

- A ficha de estudante exige biometria do professor, mesmo quando o ADM permite senha para outras operações. A ficha aguarda a autorização por até dez minutos.
- Após a autorização, a validade para iniciar a saída é configurada pelo ADM. O tempo fora de sala começa na validação da equipe de apoio.
- O prazo mínimo de cinco minutos fica registrado na API. Fechar e reabrir a ficha ou reiniciar o servidor conserva a validação e o prazo.
- Em vários aparelhos, o acompanhamento consulta a API a cada dez segundos. O cronômetro local avança a cada segundo com referência no horário retornado pela API.
- O mesmo botão de validação exige um profissional autenticado. O estudante e o professor não podem confirmar a movimentação pela API.
- Os fluxos de secretaria e saída do colégio continuam disponíveis à equipe autorizada. Saídas do colégio exigem conferência do responsável.

## Permanência na tela por cinco minutos

O app solicita a fixação da tela após o início e bloqueia sua navegação de retorno durante o prazo mínimo. A contagem e o botão de conclusão são restaurados ao reabrir o aplicativo. Ao completar cinco minutos, o app libera a fixação iniciada por ele e habilita a conclusão pela equipe.

Em celulares pessoais, o Android pede confirmação para fixar e permite que o usuário desafixe a tela. Para impedir a troca de aplicativos durante o prazo, use um aparelho dedicado gerenciado pela escola, com o pacote `br.com.passeescolar.android` autorizado para **Lock Task Mode** pelo administrador do dispositivo. O aplicativo usa automaticamente esse modo quando a política já o permite.

O Android gerencia a tecla Home, os aplicativos recentes, o desligamento e a remoção do aplicativo. A operação em aparelho pessoal depende dessas permissões do sistema. A API aplica o prazo de conclusão em ambos os modos.

Referência do Android para configuração do aparelho gerenciado. https://developer.android.com/work/dpc/dedicated-devices/lock-task-mode

## Assinatura e atualização

O APK 1.2.1 usa a mesma chave de teste das versões 1.2.0, 1.1.0 e 1.0.1, incluída em `assinatura-teste/passe-debug.p12` e configurada no build `debug`. Senha e alias estão em `app/build.gradle`. Essa chave é pública e destinada a testes. Para a distribuição institucional, gere e guarde uma chave da escola.

A versão 1.0.0 usava uma chave diferente, que ficou indisponível. Instalações com chaves diferentes exigem reinstalação. A desinstalação apaga os dados locais. Os cadastros da base existente são preservados pela migração da API ao atualizar a versão 1.0.1.

## Biometria e NFC

- A biometria forte do Android desbloqueia uma chave P-256 do Android Keystore para assinar a operação. A API confere a assinatura, o desafio de uso único, o perfil, a sessão e os dados da ação. A escola recebe a chave pública e as assinaturas. O aparelho controla os dados biométricos.
- Em modo compartilhado a API valida a chave cadastrada e a assinatura. Esta versão não valida remotamente a atestação de hardware nem a integridade do aplicativo. Cadastre a biometria apenas no aparelho pessoal do profissional. O Android reconhece as biometrias cadastradas no aparelho e não informa ao aplicativo qual dedo foi usado. O ADM administra as chaves públicas e pode revogar um vínculo sem redefinir a senha do professor. A escola pode permitir senha em outras operações. As fichas iniciadas por estudantes exigem a confirmação biométrica.
- Para gravar uma etiqueta, abra o aluno em **Gestão → Turmas, alunos e cartões → Gerenciar cartão NFC**. Use uma etiqueta NDEF gravável vazia ou já vinculada ao aplicativo. Aproxime a etiqueta até concluir a gravação e o vínculo.
- O NFC usa o leitor nativo do Android. A etiqueta contém um identificador aleatório, que é associado ao aluno na base. Etiquetas NDEF são copiáveis. A confirmação exige sessão de um profissional, passagem ativa e verificação visual do aluno pela equipe.
- O teste com uma chave de software verifica a criptografia da API. O aparelho precisa de teste de campo para biometria física e NFC.

## Um celular ou vários

**Aparelho único.** O aplicativo executa a API dentro do celular. A base local é cifrada com AES-GCM e chave protegida pelo Android Keystore. Os profissionais alternam suas contas no mesmo aparelho e a operação funciona sem internet.

**Servidor da escola.** Os celulares usam a mesma base através da API HTTPS. O servidor roda no computador da escola e precisa permanecer ligado. A rede deve permitir acesso dos aparelhos à porta configurada. Os modos local e compartilhado usam bases diferentes. O site anterior também tem base própria.

### Servidor no Windows

1. Tenha Java 17 ou superior. O script procura `JAVA_HOME`, o Java do Android Studio e o Java do `PATH`.
2. Conecte computador e celulares à rede da escola. No computador, consulte `ipconfig` e identifique o IPv4 da interface dessa rede.
3. Abra o PowerShell na pasta do projeto e execute `.\Servidor\Iniciar-Servidor.ps1`. Informe o IPv4 e a senha do certificado. O script gera o certificado no primeiro uso e imprime o endereço, a impressão SHA-256 e o código inicial para criar o administrador.
4. No Android, abra **Modo de conexão → Servidor da escola**. Digite o endereço HTTPS exibido e a impressão SHA-256. A impressão é necessária para o certificado autoassinado e deve ser copiada do próprio servidor.
5. No primeiro celular, entre em **Sou ADM** e use o código inicial do terminal para ativar o primeiro administrador. Depois, cadastre os profissionais e conecte os demais aparelhos ao mesmo endereço.

A base do servidor fica em `Servidor/passe-data/escola.json`. Faça cópias da base com o servidor parado e guarde a pasta em um perfil com acesso restrito. O servidor armazena senhas como hashes PBKDF2 com salt. A proteção do arquivo de dados no computador depende das permissões e da criptografia do disco da escola. Se o endereço IP mudar, emita um certificado com o novo IP, confira sua impressão e atualize a conexão dos aparelhos.

Para iniciar manualmente em qualquer sistema, use o JDK 17 e um certificado PKCS#12 com SAN para o nome ou IP do servidor. Defina `PASSE_TLS_PASSWORD` no ambiente do processo e execute a partir da pasta do projeto.

```text
java -cp "Servidor/lib/*" br.com.passeescolar.server.PasseServer --bind 192.168.1.10 --port 8443 --keystore caminho-do-certificado.p12 --data pasta-de-dados
```

O Android exige HTTPS, valida o nome do servidor e usa a impressão cadastrada ou a cadeia de confiança padrão. O servidor é uma aplicação para rede da escola e mantém o acesso inicial protegido por código temporário.

## Compilar e verificar

- Gradle Wrapper 8.9, Android Gradle Plugin 8.7.3, SDK 35, Java 17. No Android Studio, deixe o SDK local ser configurado pelo IDE.
- `gradlew.bat :app:assembleDebug` gera `app/build/outputs/apk/debug/app-debug.apk`.
- `gradlew.bat :server:integrationTest` executa os testes da API com dados fictícios.
- `gradlew.bat :server:installDist` compila a distribuição do servidor do código-fonte.

A compilação do APK entregue usou as ferramentas do Android SDK 35, incluindo AAPT2, D8, zipalign e apksigner. A assinatura e o manifesto foram verificados. O projeto usa os repositórios oficiais do Gradle, Google e Maven Central.


## Identidade visual e fontes públicas

A marca do aplicativo é Programação Orientada a Dejetos 💩, com nome em marrom e ícone vetorial de cocô. Os cabeçalhos, os painéis, a ficha do estudante e os avisos usam o mesmo nome. O Android define a apresentação do nome no instalador, no lançador e na confirmação biométrica. O colégio de referência fica na Rua XV de Novembro, 1775, Centro, Campo Largo, PR.

- Cadastro público da Secretaria da Educação do Paraná. https://www.educacao.pr.gov.br/EducacaoProfissional/Endereco/SAGRADA-FAMILIA-C-E-EF-M-N
- Histórico e centenário publicados pela Câmara de Campo Largo. https://www.campolargo.pr.leg.br/institucional/noticias/100-anos-do-colegio-estadual-sagrada-familia-teve-noite-de-homenagens-e-emocao-na-camara-de-campo-largo
- Fotografia pública da fachada usada como referência visual. https://folhadecampolargo.com.br/noticia/53589/colegio-sagrada-familia-recebe-selo-da-secretaria-de-educaca

## Verificações da versão 1.2.1

A suíte `:server:integrationTest` executou 105 verificações, incluindo a migração do catálogo, o login de teste e o isolamento da base escolar. O prazo de cinco minutos foi verificado com um relógio controlado, incluindo o último milissegundo anterior à liberação. As assinaturas desses testes usam chaves de software.

O cliente HTTPS usado no Android passou por outras 21 verificações contra o servidor empacotado no projeto. Foram verificados o certificado, o nome do servidor, a ativação ADM, o login, a criação e a edição de cadastros, o encerramento da sessão e a recuperação dos dados após reiniciar o servidor. Os dados foram gravados e conferidos em disco em um ambiente de teste local. A base compartilhada usa o arquivo `Servidor/passe-data/escola.json`. A conexão com um servidor real da escola exige configurar o endereço HTTPS e a impressão SHA-256 desse servidor.

O APK foi compilado com SDK 35, alinhado e validado com `apksigner`. O identificador do aplicativo e o certificado de assinatura foram conferidos contra a versão 1.2.0. A validação visual e os testes de sensor biométrico, NFC, fixação de tela e armazenamento protegido no celular dependem de um aparelho Android físico.
