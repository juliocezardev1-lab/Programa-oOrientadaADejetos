const $ = selector => document.querySelector(selector);
let user = null;
let catalogs;
let page = 'active';
let activePage = 1;
let historyPage = 1;
let version = 0;
let anchor = Date.now();
let elapsedAnchor = performance.now();
let thresholds = { alerta_minutos: 10, critico_minutos: 15 };

function element(tag, text, className) {
  const result = document.createElement(tag);
  if (text !== undefined) result.textContent = text;
  if (className) result.className = className;
  return result;
}

function notice(message, error = false) {
  $('#notice').textContent = message;
  $('#notice').className = error ? 'error' : '';
  $('#notice').hidden = !message;
}

async function api(path, method = 'GET', body) {
  const response = await fetch(path, {
    method, headers: { 'Content-Type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const result = response.status === 204 ? null : await response.json();
  if (!response.ok) {
    if (response.status === 401) showLogin();
    throw new Error(result.erro || 'Não foi possível concluir a operação.');
  }
  return result;
}

function guard(action) {
  return async event => {
    event?.preventDefault();
    try { await action(event); }
    catch (error) { notice(error.message || 'Confira a conexão com o servidor.', true); }
  };
}

function showLogin() {
  user = null;
  version++;
  $('#login-panel').hidden = false;
  $('#application').hidden = true;
  $('#account').hidden = true;
  for (const id of ['#active-results', '#history-results', '#break-results']) $(id).replaceChildren();
}

function fillSelect(select, options, label, initial = true) {
  select.replaceChildren();
  if (initial) {
    const option = element('option', 'Selecione'); option.value = ''; select.append(option);
  }
  for (const value of options) {
    const option = element('option', label(value)); option.value = value.id; select.append(option);
  }
}

async function enter(current) {
  user = current;
  catalogs = await api('/catalogos');
  $('#login-panel').hidden = true;
  $('#application').hidden = false;
  $('#account').hidden = false;
  $('#account-name').textContent = `${user.nome} · ${user.perfil}`;
  $('#issue-nav').hidden = user.perfil !== 'PROFESSOR';
  $('#breaks-nav').hidden = user.perfil !== 'PEDAGOGIA';
  fillSelect($('#student'), catalogs.alunos, value => `${value.nome} · ${value.turma}`);
  fillSelect($('#destination'), catalogs.destinos, value => value.nome, false);
  $('#issue-form').reset();
  $('#other-label').hidden = true;
  $('#other-destination').required = false;
  for (const id of ['#class-filter', '#break-class']) {
    fillSelect($(id), catalogs.turmas, value => value.nome);
    $(id).options[0].textContent = 'Todas as turmas';
  }
  $('#issuer').textContent = `Professor responsável · ${user.nome}`;
  activePage = 1; historyPage = 1;
  await selectPage('active');
}

async function selectPage(selected) {
  if (selected === 'issue' && user.perfil !== 'PROFESSOR') return;
  if (selected === 'breaks' && user.perfil !== 'PEDAGOGIA') return;
  page = selected;
  version++;
  for (const view of document.querySelectorAll('.page')) view.hidden = view.id !== selected;
  for (const button of document.querySelectorAll('[data-page]')) button.classList.toggle('secondary', button.dataset.page !== selected);
  if (page === 'active') await loadActive();
  if (page === 'history') await loadHistory();
  if (page === 'breaks') await loadBreaks();
}

function date(value) {
  return value === null || value === undefined ? '—' : new Intl.DateTimeFormat('pt-BR', {
    timeZone: 'America/Sao_Paulo', dateStyle: 'short', timeStyle: 'medium',
  }).format(new Date(value));
}

function updateTimers() {
  const now = anchor + performance.now() - elapsedAnchor;
  for (const timer of document.querySelectorAll('[data-departure]')) {
    const elapsed = Math.max(0, now - Number(timer.dataset.departure));
    const seconds = Math.floor(elapsed / 1000);
    timer.textContent = `${String(Math.floor(seconds / 60)).padStart(2, '0')}:${String(seconds % 60).padStart(2, '0')} fora de sala`;
    timer.closest('.record').classList.toggle('attention', elapsed >= thresholds.alerta_minutos * 60_000 && elapsed < thresholds.critico_minutos * 60_000);
    timer.closest('.record').classList.toggle('critical', elapsed >= thresholds.critico_minutos * 60_000);
  }
}

async function loadActive() {
  const serial = ++version;
  const query = new URLSearchParams({ busca: $('#search').value, turma: $('#class-filter').value, pagina: activePage, limite: 50 });
  const data = await api(`/autorizacoes/ativas?${query}`);
  if (!user || page !== 'active' || serial !== version) return;
  anchor = data.agora; elapsedAnchor = performance.now();
  thresholds = data.limites;
  $('#thresholds').textContent = `Consulta atualizada a cada cinco segundos. Atenção a partir de ${thresholds.alerta_minutos} minutos e alerta crítico a partir de ${thresholds.critico_minutos} minutos.`;
  const target = $('#active-results'); target.replaceChildren();
  $('#active-count').textContent = `${data.total} autorização(ões) ativa(s) para esta busca`;
  $('#active-page').textContent = `Página ${activePage} de ${Math.max(1, Math.ceil(data.total / 50))}`;
  $('#active-previous').disabled = activePage === 1;
  $('#active-next').disabled = activePage * 50 >= data.total;
  for (const record of data.autorizacoes) {
    const card = element('article', undefined, 'card record');
    card.append(element('h2', record.aluno), element('p', `${record.turma} · ${record.destino}`));
    if (record.detalhe_destino) card.append(element('p', record.detalhe_destino));
    card.append(element('p', record.professor, 'hint'), element('span', record.status.replaceAll('_', ' '), 'badge'));
    if (record.status === 'EM_ANDAMENTO') {
      const timer = element('p', '', 'timer'); timer.dataset.departure = record.saida_em;
      card.append(timer, element('p', `Saída ${date(record.saida_em)}`, 'hint'));
    } else card.append(element('p', `Pendente até ${date(record.expira_em)}`, 'hint'));
    if (user.perfil !== 'PROFESSOR') {
      const returning = record.status === 'EM_ANDAMENTO';
      const action = element('button', returning ? 'Registrar retorno' : 'Validar saída');
      action.addEventListener('click', guard(async () => {
        action.disabled = true;
        try {
          await api(`/autorizacoes/${record.id}/${returning ? 'retorno' : 'saida'}`, 'PATCH', {});
          notice(returning ? 'Retorno registrado no histórico.' : 'Saída validada. O cronômetro começou.');
          await loadActive();
        } finally { action.disabled = false; }
      }));
      card.append(action);
    }
    target.append(card);
  }
  if (!data.total) target.append(element('p', 'Nenhuma autorização ativa encontrada.'));
  updateTimers();
}

async function loadHistory() {
  const serial = ++version;
  const form = new FormData($('#history-form'));
  const query = new URLSearchParams({ busca: form.get('busca'), status: form.get('status'), pagina: historyPage, limite: 50 });
  if (form.get('de')) query.set('de', Date.parse(`${form.get('de')}T00:00:00-03:00`));
  if (form.get('ate')) query.set('ate', Date.parse(`${form.get('ate')}T23:59:59.999-03:00`));
  const data = await api(`/autorizacoes?${query}`);
  if (!user || page !== 'history' || serial !== version) return;
  const target = $('#history-results'); target.replaceChildren();
  for (const record of data.autorizacoes) {
    const row = element('tr');
    for (const value of [record.aluno, record.turma, record.professor, record.destino + (record.detalhe_destino ? ` · ${record.detalhe_destino}` : ''), record.status,
      date(record.criada_em), date(record.saida_em), date(record.retorno_em)]) row.append(element('td', value));
    target.append(row);
  }
  if (!data.total) { const row = element('tr'); const cell = element('td', 'Nenhum registro encontrado.'); cell.colSpan = 8; row.append(cell); target.append(row); }
  $('#history-count').textContent = `${data.total} registro(s) · página ${historyPage}`;
  $('#previous').disabled = historyPage === 1;
  $('#next').disabled = historyPage * 50 >= data.total;
}

async function loadBreaks() {
  const data = await api('/intervalos');
  if (!user || page !== 'breaks') return;
  const target = $('#break-results'); target.replaceChildren();
  const days = ['', 'Segunda-feira', 'Terça-feira', 'Quarta-feira', 'Quinta-feira', 'Sexta-feira', 'Sábado', 'Domingo'];
  const time = value => `${String(Math.floor(value / 60)).padStart(2, '0')}:${String(value % 60).padStart(2, '0')}`;
  for (const record of data.intervalos) {
    const card = element('article', undefined, 'card');
    card.append(element('strong', record.turma), element('p', `${days[record.dia_semana]} · ${time(record.inicio_minutos)} às ${time(record.fim_minutos)}`));
    const remove = element('button', 'Remover intervalo', 'secondary');
    remove.addEventListener('click', guard(async () => { await api(`/intervalos/${record.id}`, 'DELETE'); await loadBreaks(); }));
    card.append(remove); target.append(card);
  }
  if (!data.intervalos.length) target.append(element('p', 'Cadastre os horários para ativar o bloqueio de recreio.'));
}

$('#login-form').addEventListener('submit', guard(async () => {
  const body = Object.fromEntries(new FormData($('#login-form')));
  const data = await api('/sessao', 'POST', body);
  $('#login-form').reset(); notice(''); await enter(data.usuario);
}));
$('#logout').addEventListener('click', guard(async () => { await api('/sessao', 'DELETE'); showLogin(); notice(''); }));
for (const button of document.querySelectorAll('[data-page]')) button.addEventListener('click', guard(() => selectPage(button.dataset.page)));
$('#refresh').addEventListener('click', guard(loadActive));
let debounce;
$('#search').addEventListener('input', () => { clearTimeout(debounce); activePage = 1; debounce = setTimeout(guard(loadActive), 180); });
$('#class-filter').addEventListener('change', guard(async () => { activePage = 1; await loadActive(); }));
$('#active-previous').addEventListener('click', guard(async () => { activePage--; await loadActive(); }));
$('#active-next').addEventListener('click', guard(async () => { activePage++; await loadActive(); }));
$('#history-form').addEventListener('submit', guard(async () => { historyPage = 1; await loadHistory(); }));
$('#previous').addEventListener('click', guard(async () => { historyPage--; await loadHistory(); }));
$('#next').addEventListener('click', guard(async () => { historyPage++; await loadHistory(); }));
$('#destination').addEventListener('change', () => {
  const other = catalogs.destinos.find(value => value.id === Number($('#destination').value))?.codigo === 'OUTRO';
  $('#other-label').hidden = !other; $('#other-destination').required = other;
});
$('#issue-form').addEventListener('submit', guard(async () => {
  const body = Object.fromEntries(new FormData($('#issue-form')));
  body.aluno_id = Number(body.aluno_id); body.destino_id = Number(body.destino_id);
  await api('/autorizacoes', 'POST', body);
  notice('Autorização emitida. O inspetor já pode consultá-la.');
  await selectPage('active');
}));
$('#break-form').addEventListener('submit', guard(async () => {
  const body = Object.fromEntries(new FormData($('#break-form')));
  body.turma_id = body.turma_id ? Number(body.turma_id) : null; body.dia_semana = Number(body.dia_semana);
  await api('/intervalos', 'POST', body); notice('Intervalo cadastrado.'); await loadBreaks();
}));
setInterval(() => { if (user && page === 'active') guard(loadActive)(); }, 5000);
setInterval(updateTimers, 1000);
try { await enter((await api('/sessao')).usuario); }
catch { showLogin(); }
