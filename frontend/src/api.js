export class ApiError extends Error {
  constructor(status) {
    super(`Request failed (${status})`);
    this.status = status;
  }
}

async function send(path, { token, ...options } = {}) {
  const headers = {};
  if (options.body) headers['Content-Type'] = 'application/json';
  if (token) headers.Authorization = `Bearer ${token}`;
  const response = await fetch(path, { ...options, headers });
  if (!response.ok) throw new ApiError(response.status);
  return response.status === 204 ? null : response.json();
}

export function login(username, password) {
  return send('/api/auth/login', { method: 'POST', body: JSON.stringify({ username, password }) });
}

export function searchProducts({ query, category, page, size }, token, signal) {
  const params = new URLSearchParams({ q: query, category, page, size });
  return send(`/api/products/search?${params}`, { token, signal });
}

export function hideProduct(id, token) {
  return send(`/api/products/${encodeURIComponent(id)}/visibility`, {
    method: 'PATCH', token, body: JSON.stringify({ active: false })
  });
}
