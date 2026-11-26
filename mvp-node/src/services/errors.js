export class ApiError extends Error {
  constructor(status, message) { super(message); this.status = status; }
}

export function positiveInteger(value, label) {
  if (typeof value !== 'number' || !Number.isSafeInteger(value) || value < 1) {
    throw new ApiError(400, `${label} deve ser um número inteiro positivo.`);
  }
  return value;
}

export function requireRole(user, ...roles) {
  if (!roles.includes(user.perfil)) throw new ApiError(403, 'Seu perfil não pode realizar esta operação.');
}
