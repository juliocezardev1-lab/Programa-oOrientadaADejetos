export function execute(action, { user, body, id, query }, service) {
  switch (action) {
    case 'catalogs': return { status: 200, data: service.catalogs(user) };
    case 'active': return { status: 200, data: service.list(user, query, true) };
    case 'history': return { status: 200, data: service.list(user, query) };
    case 'create': return { status: 201, data: { autorizacao: service.create(user, body) } };
    case 'start': return { status: 200, data: { autorizacao: service.move(user, id, false) } };
    case 'finish': return { status: 200, data: { autorizacao: service.move(user, id, true) } };
    case 'intervals': return { status: 200, data: { intervalos: service.intervals() } };
    case 'createInterval': return { status: 201, data: service.createInterval(user, body) };
    case 'deleteInterval': service.deleteInterval(user, id); return { status: 204 };
    default: throw new Error('Ação desconhecida.');
  }
}
