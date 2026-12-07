import { afterEach, describe, expect, it, vi } from 'vitest';
import { api, ApiError, authorization, request, validateJob } from './api.js';

const session = { owner: '00000000-0000-4000-8000-000000000001', password: 'fixture-password-α' };
const job = { id: '00000000-0000-4000-8000-000000000002', labVersionId: 'lab-v1', status: 'QUEUED',
  submissionFingerprint: 'a'.repeat(64), expectedSourceSha256: 'b'.repeat(64), createdAt: '2026-12-07T00:00:00Z', expiresAt: '2026-12-07T00:15:00Z' };
const response = (body, status = 200) => new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
afterEach(() => vi.unstubAllGlobals());

describe('middleware API boundary', () => {
  it('encodes UTF-8 credentials and sends neither cookies nor followable redirects', async () => {
    const fetcher = vi.fn().mockResolvedValue(response([]));
    await request('/api/v1/labs', session, {}, fetcher);
    expect(fetcher.mock.calls[0][1]).toMatchObject({ credentials: 'omit', redirect: 'error', cache: 'no-store' });
    const decoded = new TextDecoder().decode(Uint8Array.from(atob(authorization(session).slice(6)), character => character.charCodeAt(0)));
    expect(decoded).toBe(`${session.owner}:${session.password}`);
  });
  it('treats network failures and unreadable successful responses as uncertain/retryable', async () => {
    await expect(request('/api', session, {}, async () => { throw new Error('internal secret'); })).rejects.toMatchObject({ status: 0, retryable: true });
    await expect(request('/api', session, {}, async () => new Response('not JSON'))).rejects.toMatchObject({ status: 0, retryable: true });
  });
  it('distinguishes temporary queue/database failures from definitive conflicts', async () => {
    await expect(request('/api', session, {}, async () => response({ code: 'QUEUE_FULL' }, 429))).rejects.toMatchObject({ retryable: true, status: 429 });
    await expect(request('/api', session, {}, async () => response({ code: 'IDEMPOTENCY_CONFLICT' }, 409))).rejects.toMatchObject({ retryable: false, status: 409 });
    try { await request('/api', session, {}, async () => response({ message: 'private SQL details' }, 500)); }
    catch (error) { expect(error.message).not.toContain('SQL'); expect(error).toBeInstanceOf(ApiError); }
  });
  it('retries with precisely the same body/key and validates the accepted job', async () => {
    const fetcher = vi.fn().mockResolvedValue(response(job)); vi.stubGlobal('fetch', fetcher);
    const pending = { key: 'original-key', body: '{"original":"code"}', payload: { labVersionId: 'lab-v1' } };
    await api.submit(session, pending); await api.submit(session, pending);
    expect(fetcher.mock.calls.map(call => [call[1].headers['Idempotency-Key'], call[1].body])).toEqual([
      ['original-key', pending.body], ['original-key', pending.body],
    ]);
  });
  it('never invents successful assessment states or accepts another job identity', async () => {
    expect(validateJob(job)).toEqual(job);
    expect(() => validateJob({ ...job, status: 'PASSED' })).toThrow('unsupported');
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response(job)));
    await expect(api.job(session, '00000000-0000-4000-8000-000000000099')).rejects.toThrow('different job');
  });
  it('honors cancellation even when the signal was already aborted', async () => {
    const controller = new AbortController(); controller.abort();
    const fetcher = vi.fn().mockImplementation(async (url, options) => {
      expect(options.signal.aborted).toBe(true); throw new DOMException('Cancelled', 'AbortError');
    });
    await expect(request('/api', session, { signal: controller.signal }, fetcher)).rejects.toMatchObject({ status: 0 });
  });
});
