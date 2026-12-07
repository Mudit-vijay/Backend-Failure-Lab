export const API_BASE = import.meta.env.VITE_API_BASE || '/api';
if (!API_BASE.startsWith('/') || API_BASE.startsWith('//') || API_BASE.includes('://')) {
  throw new Error('VITE_API_BASE must be a same-origin path');
}
export const ROUTES = {
  labs: `${API_BASE}/v1/labs`,
  lab: id => `${API_BASE}/v1/labs/${encodeURIComponent(id)}`,
  jobs: `${API_BASE}/v1/jobs`,
  job: id => `${API_BASE}/v1/jobs/${encodeURIComponent(id)}`,
};
export const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
export const SHA256 = /^[a-f0-9]{64}$/;

export class ApiError extends Error {
  constructor(message, status = 0, code = 'CONNECTION_ERROR') {
    super(message); this.name = 'ApiError'; this.status = status; this.code = code;
    this.retryable = status === 0 || status === 408 || status === 429 || status >= 500;
  }
}

export function authorization(session) {
  const bytes = new TextEncoder().encode(`${session.owner}:${session.password}`);
  return `Basic ${btoa(Array.from(bytes, byte => String.fromCharCode(byte)).join(''))}`;
}

export async function request(url, session, options = {}, fetcher = fetch) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 15000);
  const abort = () => controller.abort();
  options.signal?.addEventListener('abort', abort, { once: true });
  if (options.signal?.aborted) controller.abort();
  try {
    const response = await fetcher(url, {
      ...options, signal: controller.signal, credentials: 'omit', redirect: 'error', cache: 'no-store',
      headers: { Accept: 'application/json', ...options.headers, Authorization: authorization(session) },
    });
    let body;
    try { body = await response.json(); } catch { throw new ApiError('The service returned an unreadable response. Retry with the same submission key.', response.ok ? 0 : response.status); }
    if (!response.ok) {
      const messages = {
        401: 'Your operator ID or password was not accepted. Connect again.',
        403: 'This account cannot access this resource.',
        404: 'This lab or submission is not available to your account.',
        409: 'This submission key already belongs to different code. The original job was not changed.',
        413: 'This submission is too large. Reduce the replacement files and try again.',
        429: 'The queue is full. Your code is kept here; retry this submission shortly.',
        503: 'The database is temporarily unavailable. Retry the same submission.',
      };
      throw new ApiError(messages[response.status] || (response.status < 500 ? body.message : null) || 'The service is unavailable. Please retry.', response.status, body.code);
    }
    return body;
  } catch (error) {
    if (error instanceof ApiError) throw error;
    throw new ApiError('Could not confirm the response. Your submission may have arrived; retry it with the same key.');
  } finally {
    clearTimeout(timer); options.signal?.removeEventListener('abort', abort);
  }
}

export function validateJob(job) {
  if (!job || !UUID.test(job.id) || typeof job.labVersionId !== 'string'
      || !['QUEUED', 'EXPIRED'].includes(job.status) || !SHA256.test(job.submissionFingerprint)
      || !SHA256.test(job.expectedSourceSha256) || !Number.isFinite(Date.parse(job.createdAt))
      || !Number.isFinite(Date.parse(job.expiresAt))) throw new ApiError('The service returned an unsupported job response. The submission key is retained.');
  return job;
}

export const api = {
  labs: (session, signal) => request(ROUTES.labs, session, { signal }),
  lab: (session, id, signal) => request(ROUTES.lab(id), session, { signal }),
  async submit(session, pending, signal) {
    const job = validateJob(await request(ROUTES.jobs, session, {
      method: 'POST', signal,
      headers: { 'Content-Type': 'application/json', 'Idempotency-Key': pending.key },
      body: pending.body,
    }));
    if (job.labVersionId !== pending.payload.labVersionId) throw new ApiError('The response belongs to another lab. Retry the original submission.');
    return job;
  },
  async job(session, id, signal) {
    const job = validateJob(await request(ROUTES.job(id), session, { signal }));
    if (job.id !== id) throw new ApiError('The service returned a different job.');
    return job;
  },
};
