export const routes = [
  ['POST', /^\/sessao$/, 'login', true],
  ['GET', /^\/sessao$/, 'session'],
  ['DELETE', /^\/sessao$/, 'logout'],
  ['GET', /^\/catalogos$/, 'catalogs'],
  ['GET', /^\/autorizacoes\/ativas$/, 'active'],
  ['GET', /^\/autorizacoes$/, 'history'],
  ['POST', /^\/autorizacoes$/, 'create'],
  ['PATCH', /^\/autorizacoes\/(\d+)\/saida$/, 'start'],
  ['PATCH', /^\/autorizacoes\/(\d+)\/retorno$/, 'finish'],
  ['GET', /^\/intervalos$/, 'intervals'],
  ['POST', /^\/intervalos$/, 'createInterval'],
  ['DELETE', /^\/intervalos\/(\d+)$/, 'deleteInterval'],
];
