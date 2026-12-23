const API = '/api/v1/admin/staffing-requests';

async function decode(response) {
  const payload = await response.json().catch(() => null);
  if (!response.ok) {
    const error = new Error(typeof payload?.message === 'string'
      ? payload.message : 'Не удалось выполнить запрос. Попробуйте ещё раз.');
    error.status = response.status;
    error.code = payload?.code;
    error.traceId = payload?.traceId;
    error.fields = payload?.fieldErrors ?? [];
    throw error;
  }
  return payload ?? {};
}

async function csrfHeaders() {
  const csrf = await decode(await fetch('/api/v1/auth/csrf', { credentials: 'include' }));
  const cookieToken = () => {
    const cookie = document.cookie.match(/(?:^|; )XSRF-TOKEN=([^;]*)/)?.[1];
    return cookie ? decodeURIComponent(cookie) : null;
  };
  const token = csrf.token ?? csrf.csrfToken ?? cookieToken();
  return token ? { [csrf.headerName ?? csrf.header ?? 'X-XSRF-TOKEN']: token } : {};
}

export async function getStaffStaffingRequestQueue({ page = 0, size = 20 } = {}) {
  const params = new URLSearchParams({ page: String(page), size: String(size) });
  return decode(await fetch(`${API}?${params}`, { credentials: 'include' }));
}

export async function getStaffStaffingAssignees() {
  return decode(await fetch(`${API}/assignees`, { credentials: 'include' }));
}

export async function assignStaffStaffingRequest(id, username, expectedVersion) {
  const headers = await csrfHeaders();
  return decode(await fetch(`${API}/${encodeURIComponent(id)}/assignment`, {
    method: 'PUT', credentials: 'include',
    headers: { 'Content-Type': 'application/json', ...headers },
    body: JSON.stringify({ username, expectedVersion }),
  }));
}

const requestCandidatesUrl = id => `${API}/${encodeURIComponent(id)}/candidates`;
const candidateLinkUrl = (id, linkId) => `${requestCandidatesUrl(id)}/${encodeURIComponent(linkId)}`;

export async function getStaffingRequestCandidates(id, { signal } = {}) {
  return decode(await fetch(requestCandidatesUrl(id), { credentials: 'include', signal }));
}

export async function attachStaffingRequestCandidate(id, { candidateId, cvId, expectedVersion }) {
  const headers = await csrfHeaders();
  return decode(await fetch(requestCandidatesUrl(id), {
    method: 'POST', credentials: 'include',
    headers: { 'Content-Type': 'application/json', ...headers },
    body: JSON.stringify({ candidateId, cvId, expectedVersion }),
  }));
}

export async function removeStaffingRequestCandidate(id, linkId, expectedVersion) {
  const headers = await csrfHeaders();
  const params = new URLSearchParams({ expectedVersion: String(expectedVersion) });
  return decode(await fetch(`${candidateLinkUrl(id, linkId)}?${params}`, {
    method: 'DELETE', credentials: 'include', headers,
  }));
}

export async function completeStaffingSelection(id, expectedVersion) {
  const headers = await csrfHeaders();
  return decode(await fetch(`${requestCandidatesUrl(id)}/complete`, {
    method: 'POST', credentials: 'include',
    headers: { 'Content-Type': 'application/json', ...headers },
    body: JSON.stringify({ expectedVersion }),
  }));
}

export const staffingCandidateCvUrl = (id, linkId) => `${candidateLinkUrl(id, linkId)}/cv`;

export async function downloadStaffingRequestCandidateCv(id, linkId) {
  const response = await fetch(staffingCandidateCvUrl(id, linkId), { credentials: 'include' });
  if (!response.ok) await decode(response);
  return response.blob();
}

const DELIVERIES = '/api/v1/admin/staffing-deliveries';
export const staffingDeliveryUrl = id => `${DELIVERIES}/${encodeURIComponent(id)}`;

export async function getStaffingDeliveryQueue(page) {
  return decode(await fetch(`${DELIVERIES}?page=${page}`, { credentials: 'include' }));
}

export async function getStaffingDelivery(id, signal) {
  return decode(await fetch(staffingDeliveryUrl(id), { credentials: 'include', signal }));
}

export async function prepareStaffingDeliveryCv(id, linkId, expectedVersion, file) {
  const body = new FormData();
  body.append('file', file, file.name);
  return decode(await fetch(
    `${staffingDeliveryUrl(id)}/copies/${encodeURIComponent(linkId)}?expectedVersion=${expectedVersion}`,
    { method: 'PUT', credentials: 'include', headers: await csrfHeaders(), body },
  ));
}

export async function removeStaffingDeliveryCv(id, linkId, expectedVersion) {
  return decode(await fetch(
    `${staffingDeliveryUrl(id)}/copies/${encodeURIComponent(linkId)}?expectedVersion=${expectedVersion}`,
    { method: 'DELETE', credentials: 'include', headers: await csrfHeaders() },
  ));
}

export async function sendStaffingDelivery(id, expectedVersion) {
  return decode(await fetch(`${staffingDeliveryUrl(id)}/send`, {
    method: 'POST', credentials: 'include', headers: { 'Content-Type': 'application/json', ...await csrfHeaders() },
    body: JSON.stringify({ expectedVersion }),
  }));
}
