const API = '/api/v1';

async function decode(response) {
  const payload = await response.json().catch(() => null);
  if (!response.ok) {
    const message = typeof payload?.message === 'string' ? payload.message : 'Не удалось выполнить запрос. Попробуйте ещё раз.';
    const error = new Error(message);
    error.status = response.status;
    error.code = payload?.code;
    throw error;
  }
  return payload ?? {};
}

function cookie(name) {
  const match = document.cookie.match(new RegExp(`(?:^|; )${name.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}=([^;]*)`));
  return match ? decodeURIComponent(match[1]) : null;
}

async function csrfHeaders() {
  const payload = await decode(await fetch(`${API}/auth/csrf`, { credentials: 'include' }));
  const token = payload.token ?? payload.csrfToken ?? cookie('XSRF-TOKEN');
  const headerName = payload.headerName ?? payload.header ?? 'X-XSRF-TOKEN';
  return token ? { [headerName]: token } : {};
}

export async function loginStaff(username, password) {
  const headers = await csrfHeaders();
  return decode(await fetch(`${API}/auth/staff/login`, {
    method: 'POST', credentials: 'include',
    headers: { 'Content-Type': 'application/json', ...headers },
    body: JSON.stringify({ username, password }),
  }));
}

export async function getStaffSession() {
  return decode(await fetch(`${API}/auth/staff/session`, { credentials: 'include' }));
}

export async function logoutStaff() {
  const headers = await csrfHeaders();
  return decode(await fetch(`${API}/auth/staff/logout`, { method: 'POST', credentials: 'include', headers }));
}

export async function getStaffRoles(username) {
  return decode(await fetch(`${API}/admin/staff-access/users/${encodeURIComponent(username)}/roles`, { credentials: 'include' }));
}

export async function getStaffUsersWithRoles() {
  return decode(await fetch(`${API}/admin/staff-access/users`, { credentials: 'include' }));
}

export async function replaceStaffRoles(username, roles) {
  const headers = await csrfHeaders();
  return decode(await fetch(`${API}/admin/staff-access/users/${encodeURIComponent(username)}/roles`, {
    method: 'PUT', credentials: 'include',
    headers: { 'Content-Type': 'application/json', ...headers },
    body: JSON.stringify({ roles }),
  }));
}

export async function getManualReviewQueue(page = 0, size = 20) {
  return decode(await fetch(`${API}/admin/partner-applications?page=${page}&size=${size}`, {
    credentials: 'include',
  }));
}

export async function getPartnerApplication(id) {
  return decode(await fetch(`${API}/admin/partner-applications/${encodeURIComponent(id)}`, {
    credentials: 'include',
  }));
}

async function submitModerationDecision(id, decision, payload) {
  const headers = await csrfHeaders();
  return decode(await fetch(`${API}/admin/partner-applications/${encodeURIComponent(id)}/${decision}`, {
    method: 'POST', credentials: 'include',
    headers: { 'Content-Type': 'application/json', ...headers },
    body: JSON.stringify(payload),
  }));
}

export const approvePartnerApplication = (id, assignedManagerUsername) =>
  submitModerationDecision(id, 'approve', assignedManagerUsername ? { assignedManagerUsername } : {});
export const rejectPartnerApplication = (id, reason) =>
  submitModerationDecision(id, 'reject', { reason });
export const requestPartnerApplicationChanges = (id, reason) =>
  submitModerationDecision(id, 'request-changes', { reason });

export async function getPublicPortalMode(signal) {
  return decode(await fetch(`${API}/public/portal-mode`, { credentials: 'omit', cache: 'no-store', signal }));
}

export async function getAdminPortalMode(signal) {
  return decode(await fetch(`${API}/admin/portal-mode`, {
    credentials: 'include', cache: 'no-store', signal,
  }));
}

export async function updatePortalMode(mode, expectedVersion) {
  return decode(await fetch(`${API}/admin/portal-mode`, {
    method: 'PUT', credentials: 'include',
    headers: { 'Content-Type': 'application/json', ...await csrfHeaders() },
    body: JSON.stringify({ mode, expectedVersion }),
  }));
}

const partnerEmailSettingsPath = `${API}/admin/partner-email-settings`;

export async function getPartnerEmailSettings(signal) {
  return decode(await fetch(partnerEmailSettingsPath, { credentials: 'include', cache: 'no-store', signal }));
}

export async function updatePartnerEmailSettings(settings) {
  return decode(await fetch(partnerEmailSettingsPath, {
    method: 'PUT', credentials: 'include',
    headers: { 'Content-Type': 'application/json', ...await csrfHeaders() },
    body: JSON.stringify(settings),
  }));
}
