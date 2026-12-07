export function sourceBytes(text) {
  if (typeof text !== 'string' || !text.isWellFormed() || text.includes('\0')) throw new Error('Files must contain valid Unicode text without NUL characters.');
  return new TextEncoder().encode(text).length;
}

export function changedFiles(lab, drafts) {
  return lab.files.filter(file => file.editable && (drafts[file.path] ?? file.content) !== file.content)
    .map(file => ({ path: file.path, content: drafts[file.path] }));
}

export function createSubmission(lab, drafts, owner, newKey = () => crypto.randomUUID()) {
  const files = changedFiles(lab, drafts);
  let total = 0;
  for (const file of files) {
    const bytes = sourceBytes(file.content); total += bytes;
    if (bytes > lab.maxFileBytes) throw new Error(`${file.path.split('/').at(-1)} exceeds the ${lab.maxFileBytes / 1024} KiB file limit.`);
  }
  if (total > lab.maxSubmissionBytes) throw new Error('Your changed files exceed this lab’s total submission limit.');
  const payload = Object.freeze({ labVersionId: lab.id, configurationSha256: lab.configurationSha256,
    files: Object.freeze(files.map(file => Object.freeze({ ...file }))) });
  const body = JSON.stringify(payload);
  if (new TextEncoder().encode(body).length > 2 * 1024 * 1024) throw new Error('The encoded submission exceeds 2 MiB.');
  return Object.freeze({ owner, key: newKey(), payload, body, createdAt: new Date().toISOString() });
}

export function validateLab(lab, summary) {
  if (!lab || lab.id !== summary.id || lab.configurationSha256 !== summary.configuration_sha256
      || lab.baseSha256 !== summary.base_sha256 || !Array.isArray(lab.files) || !lab.files.length
      || lab.maxFileBytes !== summary.max_file_bytes || lab.maxSubmissionBytes !== summary.max_submission_bytes) {
    throw new Error('This lab’s published policy has changed. Reload it before submitting.');
  }
  const paths = new Set();
  for (const file of lab.files) {
    if (!file || typeof file.path !== 'string' || typeof file.content !== 'string' || typeof file.editable !== 'boolean'
        || paths.has(file.path) || !/^[A-Za-z0-9_./-]+$/.test(file.path)
        || file.path.startsWith('/') || file.path.split('/').some(part => ['', '.', '..'].includes(part))) throw new Error('The lab contains invalid file metadata.');
    sourceBytes(file.content); paths.add(file.path);
  }
  return lab;
}

export function downloadFile(name, value) {
  const url = URL.createObjectURL(new Blob([JSON.stringify(value, null, 2)], { type: 'application/json' }));
  const link = document.createElement('a'); link.href = url; link.download = name;
  document.body.append(link); link.click(); link.remove(); setTimeout(() => URL.revokeObjectURL(url), 1000);
}
