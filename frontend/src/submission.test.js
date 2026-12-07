import { describe, it, expect } from 'vitest';
import { changedFiles, createSubmission, sourceBytes, validateLab } from './submission.js';

const lab = { id: 'lab-v1', configurationSha256: 'a'.repeat(64), baseSha256: 'b'.repeat(64), maxFileBytes: 20,
  maxSubmissionBytes: 30, files: [{ path: 'One.java', content: 'one', editable: true },
    { path: 'Two.java', content: 'two', editable: true }, { path: 'pom.xml', content: 'protected', editable: false }] };
const summary = { id: lab.id, configuration_sha256: lab.configurationSha256, base_sha256: lab.baseSha256,
  max_file_bytes: 20, max_submission_bytes: 30 };

describe('immutable submission snapshots', () => {
  it('retains exact key/body when drafts are edited after an ambiguous request', () => {
    const drafts = { 'One.java': 'first' };
    const snapshot = createSubmission(lab, drafts, 'owner', () => 'fixed-key');
    drafts['One.java'] = 'second';
    expect(snapshot.key).toBe('fixed-key');
    expect(JSON.parse(snapshot.body).files).toEqual([{ path: 'One.java', content: 'first' }]);
    expect(Object.isFrozen(snapshot.payload.files[0])).toBe(true);
    expect(snapshot.body).not.toContain('owner');
  });
  it('omits unchanged and protected files while preserving all changed business-logic files', () => {
    expect(changedFiles(lab, { 'One.java': 'one', 'pom.xml': 'tamper' })).toEqual([]);
    expect(createSubmission(lab, { 'One.java': 'changed', 'Two.java': 'changed too' }, 'owner', () => 'new').payload.files).toHaveLength(2);
    expect(createSubmission(lab, {}, 'owner', () => 'starter').payload.files).toEqual([]);
  });
  it('creates a distinct key for every intentional submission', () => {
    let key = 0;
    const first = createSubmission(lab, {}, 'owner', () => String(++key));
    const second = createSubmission(lab, {}, 'owner', () => String(++key));
    expect(first.key).not.toBe(second.key); expect(first.body).toBe(second.body);
  });
  it('enforces UTF-8 limits and rejects malformed Unicode/NUL before network requests', () => {
    expect(sourceBytes('😀')).toBe(4);
    expect(() => createSubmission(lab, { 'One.java': '😀'.repeat(6) }, 'owner')).toThrow('file limit');
    expect(() => createSubmission(lab, { 'One.java': 'a'.repeat(16), 'Two.java': 'b'.repeat(16) }, 'owner')).toThrow('total');
    expect(() => sourceBytes('\ud800')).toThrow('Unicode'); expect(() => sourceBytes('\0')).toThrow('Unicode');
  });
  it('bounds encoded JSON separately from raw source bytes', () => {
    const large = { ...lab, maxFileBytes: 1048576, maxSubmissionBytes: 4194304 };
    expect(() => createSubmission(large, { 'One.java': '\u0001'.repeat(400000) }, 'owner')).toThrow('2 MiB');
  });
  it('rejects stale configuration and unsafe/duplicate file catalogs', () => {
    expect(validateLab(lab, summary)).toBe(lab);
    expect(() => validateLab(lab, { ...summary, configuration_sha256: 'c'.repeat(64) })).toThrow('policy');
    expect(() => validateLab({ ...lab, files: [lab.files[0], lab.files[0]] }, summary)).toThrow('metadata');
    expect(() => validateLab({ ...lab, files: [{ path: '../bad.java', content: 'bad', editable: true }] }, summary)).toThrow('metadata');
  });
});
