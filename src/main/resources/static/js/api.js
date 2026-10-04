/**
 * api.js — the REST client.
 *
 * - Sends the session cookie automatically (same origin) and echoes the
 *   XSRF-TOKEN cookie in the X-XSRF-TOKEN header on every write.
 * - Errors are RFC 9457 problem documents; their `detail` is safe to show.
 * - A 401 means the session ended: listeners (main.js) switch to the sign-in screen.
 * - A stale CSRF token gets refreshed once and the request retried.
 */

const SAFE_METHODS = new Set(['GET', 'HEAD']);
const unauthenticatedListeners = new Set();

export class ApiError extends Error {
  constructor(message, status, code) {
    super(message);
    this.status = status;
    this.code = code;
  }
}

export function onUnauthenticated(fn) {
  unauthenticatedListeners.add(fn);
}

function csrfToken() {
  const match = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]+)/);
  return match ? decodeURIComponent(match[1]) : '';
}

async function send(method, url, body) {
  const opts = { method, headers: { Accept: 'application/json' }, credentials: 'same-origin' };
  if (!SAFE_METHODS.has(method)) opts.headers['X-XSRF-TOKEN'] = csrfToken();
  if (body instanceof FormData) {
    opts.body = body;
  } else if (body !== undefined) {
    opts.headers['Content-Type'] = 'application/json';
    opts.body = JSON.stringify(body);
  }
  try {
    return await fetch(url, opts);
  } catch {
    throw new ApiError('Could not reach the Candor server. Check your connection and try again.', 0, 'network');
  }
}

async function request(method, url, body, { quiet401 = false } = {}) {
  let res = await send(method, url, body);
  let data = await readBody(res);

  if (res.status === 403 && data.code === 'csrf_invalid') {
    await fetch('/api/auth/csrf', { credentials: 'same-origin' });
    res = await send(method, url, body);
    data = await readBody(res);
  }

  if (!res.ok) {
    if (res.status === 401 && !quiet401) unauthenticatedListeners.forEach((fn) => fn());
    const retry = res.headers.get('Retry-After');
    let message = data.detail || data.error || `Request failed (${res.status}).`;
    if (res.status === 429 && retry && !/second|minute|hour/.test(message)) message += ` Try again in ${retry}s.`;
    throw new ApiError(message, res.status, data.code);
  }
  return data;
}

async function readBody(res) {
  if (res.status === 204) return {};
  try { return await res.json(); } catch { return {}; }
}

export const api = {
  // auth & account
  csrf: () => fetch('/api/auth/csrf', { credentials: 'same-origin' }),
  me: () => request('GET', '/api/auth/me', undefined, { quiet401: true }),
  login: (email, password) => request('POST', '/api/auth/login', { email, password }, { quiet401: true }),
  register: (fields) => request('POST', '/api/auth/register', fields),
  logout: () => request('POST', '/api/auth/logout'),
  rename: (displayName) => request('PATCH', '/api/auth/me', { displayName }),
  changePassword: (currentPassword, newPassword) => request('POST', '/api/auth/password', { currentPassword, newPassword }),
  deleteAccount: (password) => request('POST', '/api/auth/delete-account', { password }),

  // board & jobs
  board: () => request('GET', '/api/board'),
  getJob: (id) => request('GET', `/api/jobs/${id}`),
  createJob: (fields) => request('POST', '/api/jobs', fields),
  updateJob: (id, patch) => request('PATCH', `/api/jobs/${id}`, patch),
  moveJob: (id, status, index) => request('PUT', `/api/jobs/${id}/position`, { status, index }),
  deleteJob: (id) => request('DELETE', `/api/jobs/${id}`),
  saveLetter: (id, letter) => request('PUT', `/api/jobs/${id}/cover-letter`, letter),

  // AI work: each returns a queued task (202) — see tasks.js
  extractDetails: (text) => request('POST', '/api/jobs/extract-details', { text }),
  analyze: (id, cvId, language) => request('POST', `/api/jobs/${id}/analysis`, { cvId, language }),
  generateLetter: (id, cvId, options) => request('POST', `/api/jobs/${id}/cover-letter/generate`, { cvId, options }),
  task: (id) => request('GET', `/api/tasks/${id}`),
  cancelTask: (id) => request('POST', `/api/tasks/${id}/cancel`),
  usage: () => request('GET', '/api/tasks/usage'),

  // CVs & backup
  uploadCv: (form) => request('POST', '/api/cvs', form),
  getCv: (id) => request('GET', `/api/cvs/${id}`),
  updateCv: (id, patch) => request('PATCH', `/api/cvs/${id}`, patch),
  deleteCv: (id) => request('DELETE', `/api/cvs/${id}`),
  importBackup: (form) => request('POST', '/api/backup/import', form)
};
