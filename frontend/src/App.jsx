import { lazy, Suspense, useEffect, useRef, useState } from 'react';
import { ArrowDownToLine, ArrowLeft, ArrowRight, BookOpen, Braces, Check, ChevronDown, ChevronRight,
  CircleHelp, Clock3, Code2, Command, ExternalLink, FileCode2, FileText, FolderOpen, GitBranch,
  Layers3, LayoutGrid, Link2, ListChecks, ListOrdered, LoaderCircle, LockKeyhole, LogOut,
  Play, Plus, RefreshCw, RotateCcw, Search, ShieldCheck, Terminal, Unplug, X } from 'lucide-react';
import starter from './catalog/starter.json';
import { api, UUID } from './api.js';
import { changedFiles, createSubmission, downloadFile, sourceBytes, validateLab } from './submission.js';

const SourceEditor = lazy(() => import('./SourceEditor.jsx'));
const views = [
  { id: 'labs', title: 'Lab library', icon: LayoutGrid },
  { id: 'submissions', title: 'My submissions', icon: ListOrdered },
  { id: 'guide', title: 'Getting started', icon: BookOpen },
];

function Status({ status }) {
  return <span className={`status status-${status.toLowerCase()}`}><i />{status === 'QUEUED' ? 'Queued' : 'Expired'}</span>;
}

function ConnectionDialog({ open, session, pending, busy, onClose, onConnect, onDisconnect }) {
  const ref = useRef(null);
  const [owner, setOwner] = useState(session?.owner || '');
  const [password, setPassword] = useState('');
  const [error, setError] = useState('');
  const [connecting, setConnecting] = useState(false);
  const operation = useRef(null);
  useEffect(() => {
    if (open) { setOwner(session?.owner || ''); setPassword(''); setError(''); ref.current?.showModal(); }
    else { operation.current?.abort(); ref.current?.close(); setPassword(''); }
    return () => operation.current?.abort();
  }, [open, session]);
  async function connect(event) {
    event.preventDefault();
    if (!UUID.test(owner.trim())) { setError('Enter the operator UUID configured in your middleware.'); return; }
    if (connecting || !password) return;
    const controller = new AbortController(); operation.current = controller;
    setConnecting(true); setError('');
    try { await onConnect({ owner: owner.trim().toLowerCase(), password }, controller.signal); if (!controller.signal.aborted) onClose(); }
    catch (failure) { if (!controller.signal.aborted) setError(failure.message); }
    finally { setConnecting(false); }
  }
  return <dialog ref={ref} className="connection-dialog" onCancel={onClose} onClick={event => { if (event.target === ref.current) onClose(); }}>
    <div className="dialog-heading"><span className="icon-tile"><Link2 size={22} /></span><button className="icon-button" aria-label="Close connection dialog" onClick={onClose}><X size={19} /></button></div>
    <p className="eyebrow">LOCAL OPERATOR ACCESS</p><h2>Connect your workspace.</h2>
    <p className="muted">Use the operator credentials from your middleware. They stay in this tab and are cleared when you disconnect.</p>
    <form onSubmit={connect}>
      <label htmlFor="operator-id">Operator ID</label><input id="operator-id" value={owner} onChange={event => setOwner(event.target.value)} readOnly={!!pending} placeholder="Your configured operator UUID" autoComplete="username" required />
      <label htmlFor="operator-password">Password</label><input id="operator-password" type="password" value={password} onChange={event => setPassword(event.target.value)} autoComplete="current-password" required />
      {pending && <p className="small muted">Reconnect with the same operator to preserve the pending submission key.</p>}
      {error && <div role="alert" className="form-error">{error}</div>}
      <button className="button primary full" disabled={connecting || busy}>{connecting ? <LoaderCircle className="spin" size={17} /> : <Link2 size={17} />}{connecting ? 'Connecting…' : session ? 'Verify connection' : 'Connect middleware'}</button>
    </form>
    {session && <button className="disconnect-button" disabled={connecting || busy} onClick={onDisconnect}><LogOut size={15} />Disconnect and clear session</button>}
    <p className="dialog-foot"><ShieldCheck size={15} />No credentials are saved in browser storage.</p>
  </dialog>;
}

function Requirements({ lab }) {
  return <ol className="requirements">{lab.requirements.map((item, index) => <li key={item.id}><span>{String(index + 1).padStart(2, '0')}</span><div><strong>{item.title}</strong><p>{item.detail}</p></div></li>)}</ol>;
}

function JobDetails({ job }) {
  return <details className="job-details"><summary>Submission details <ChevronDown size={14} /></summary><dl>
    <dt>Job ID</dt><dd>{job.id}</dd><dt>Source fingerprint</dt><dd>{job.expectedSourceSha256}</dd>
    <dt>Created</dt><dd>{new Date(job.createdAt).toLocaleString()}</dd><dt>Expires</dt><dd>{new Date(job.expiresAt).toLocaleString()}</dd>
  </dl></details>;
}

export default function App() {
  const [view, setView] = useState('labs');
  const [lab, setLab] = useState(starter);
  const [drafts, setDrafts] = useState({});
  const [selected, setSelected] = useState(starter.files.find(file => file.editable).path);
  const [session, setSession] = useState(null);
  const [dialog, setDialog] = useState(false);
  const [jobs, setJobs] = useState([]);
  const [pending, setPending] = useState(null);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState(null);
  const [pollError, setPollError] = useState('');
  const [search, setSearch] = useState('');
  const [missionTab, setMissionTab] = useState('brief');
  const [showHint, setShowHint] = useState(false);
  const inFlight = useRef(false);
  const epoch = useRef(0);
  const submitController = useRef(null);
  const pendingRef = useRef(null);
  pendingRef.current = pending;
  const changes = changedFiles(lab, drafts);
  const file = lab.files.find(item => item.path === selected) || lab.files[0];
  const content = drafts[file.path] ?? file.content;
  const editableCount = lab.files.filter(item => item.editable).length;
  const latest = jobs[0];
  const queued = jobs.filter(job => job.status === 'QUEUED').length;

  useEffect(() => {
    if (!changes.length && !pending) return;
    const warn = event => { event.preventDefault(); event.returnValue = ''; };
    window.addEventListener('beforeunload', warn);
    return () => window.removeEventListener('beforeunload', warn);
  }, [changes.length, pending]);

  const queuedIds = jobs.filter(job => job.status === 'QUEUED').map(job => job.id).join(',');
  useEffect(() => {
    if (!session || !queuedIds) return;
    const controller = new AbortController(); const ownerEpoch = epoch.current;
    let timer;
    async function poll() {
      try {
        const updates = await Promise.all(queuedIds.split(',').map(id => api.job(session, id, controller.signal)));
        if (controller.signal.aborted || epoch.current !== ownerEpoch) return;
        setJobs(previous => previous.map(job => updates.find(update => update.id === job.id) || job)); setPollError('');
      } catch (error) { if (!controller.signal.aborted && epoch.current === ownerEpoch) setPollError(error.message); }
      if (!controller.signal.aborted) timer = setTimeout(poll, 5000);
    }
    timer = setTimeout(poll, 1000);
    return () => { clearTimeout(timer); controller.abort(); };
  }, [session, queuedIds]);

  useEffect(() => () => { submitController.current?.abort(); }, []);

  async function connect(credentials, signal) {
    const summaries = await api.labs(credentials, signal);
    if (!Array.isArray(summaries)) throw new Error('The middleware returned an unsupported lab catalog.');
    const summary = summaries.find(item => item.id === lab.id);
    if (!summary) throw new Error('This lab is not published by your middleware.');
    const remote = validateLab(await api.lab(credentials, lab.id, signal), summary);
    if (changes.length && remote.configurationSha256 !== lab.configurationSha256) throw new Error('The lab policy changed. Download your edits, reset the workspace and reload before connecting.');
    if (pendingRef.current && pendingRef.current.owner !== credentials.owner) throw new Error('Reconnect as the original operator while a submission is pending.');
    if (signal.aborted) return;
    if (session && session.owner !== credentials.owner) setJobs([]);
    epoch.current++; setSession(Object.freeze(credentials)); setLab(remote); setPollError('');
    if (remote.configurationSha256 !== lab.configurationSha256) { setDrafts({}); setSelected(remote.files.find(item => item.editable)?.path || remote.files[0].path); }
    setNotice({ type: 'success', message: 'Middleware connected. You can now submit your changes.' });
  }

  function disconnect() {
    if (pending && !window.confirm('An unconfirmed submission is pending. Download its retry record first if needed. Disconnecting will clear the key and history from this tab. Continue?')) return;
    epoch.current++; submitController.current?.abort(); setSession(null); setJobs([]); setPending(null); setPollError(''); setDialog(false); setNotice(null);
  }

  async function submit(retry = false) {
    if (inFlight.current) return;
    if (!session) { setDialog(true); return; }
    if (!retry && pending) return;
    let snapshot;
    try { snapshot = retry ? pending : createSubmission(lab, drafts, session.owner); }
    catch (error) { setNotice({ type: 'error', message: error.message }); return; }
    if (!snapshot || snapshot.owner !== session.owner) return;
    inFlight.current = true; setBusy(true); setPending(snapshot); setNotice(null);
    const controller = new AbortController(); submitController.current = controller; const ownerEpoch = epoch.current;
    try {
      const job = await api.submit(session, snapshot, controller.signal);
      if (controller.signal.aborted || epoch.current !== ownerEpoch) return;
      setJobs(previous => [job, ...previous.filter(item => item.id !== job.id)]); setPending(null);
      setNotice({ type: 'success', message: job.status === 'EXPIRED' ? 'The original submission has expired. Create a new submission when you are ready.' : 'Submission received. Your job is queued.' });
    } catch (error) {
      if (controller.signal.aborted || epoch.current !== ownerEpoch) return;
      // Ambiguous responses and temporary failures retain the original body and key, even if the editor changed.
      if (!error.retryable && error.status !== 401 && error.status !== 403) setPending(null);
      setNotice({ type: 'error', message: error.message });
    } finally { inFlight.current = false; setBusy(false); }
  }

  function download() {
    downloadFile(`${lab.id}-my-changes.json`, { labVersionId: lab.id, configurationSha256: lab.configurationSha256, files: changes });
    setNotice({ type: 'success', message: 'Your changed files were downloaded. This does not include a reference answer.' });
  }

  function reset() {
    if (!file.editable || !(file.path in drafts) || drafts[file.path] === file.content) return;
    if (!window.confirm(`Reset ${file.path.split('/').at(-1)} to the starter? Other files will be kept.`)) return;
    setDrafts(previous => { const next = { ...previous }; delete next[file.path]; return next; });
  }

  function edit(value) { if (file.editable) setDrafts(previous => ({ ...previous, [file.path]: value })); }
  function openWorkspace() { setView('workspace'); setNotice(null); }
  const visible = `${lab.title} ${lab.topic} ${lab.framework} ${lab.language}`.toLowerCase().includes(search.toLowerCase());
  let bytes = 0;
  try { bytes = sourceBytes(content); } catch { /* Validation explains invalid input when submitting. */ }

  return <div className="app-shell">
    <a className="skip-link" href="#main-content">Skip to main content</a>
    <aside className="sidebar">
      <button className="brand" onClick={() => setView('labs')} aria-label="Backend Failure Lab home"><span className="brand-mark"><Code2 size={23} strokeWidth={2.2} /></span><span>backend<span className="brand-sub">failure lab<span className="brand-dot">.</span></span></span></button>
      <div className="sidebar-label">YOUR WORKSPACE</div>
      <nav aria-label="Main navigation">{views.map(item => <button key={item.id} className={`nav-item ${view === item.id || item.id === 'labs' && view === 'workspace' ? 'active' : ''}`} onClick={() => setView(item.id)} aria-current={view === item.id ? 'page' : undefined}><item.icon size={18} />{item.title}{item.id === 'submissions' && jobs.length > 0 && <span className="nav-count">{jobs.length}</span>}</button>)}</nav>
      <div className="sidebar-note"><GitBranch size={17} /><span>Less theory.<br /><strong>More “now I get it.”</strong></span></div>
      <div className="sidebar-bottom"><div className="connection-card"><span className={`connection-dot ${session ? 'connected' : ''}`} /><div><strong>{session ? 'Middleware connected' : 'Local preview'}</strong><span>{session ? 'Operator session · this tab' : 'Explore before connecting'}</span></div></div>
        <button className="operator-row" onClick={() => setDialog(true)} disabled={busy}><span className="operator-avatar"><Braces size={18} /></span><span><strong>{session ? 'Local operator' : 'Your workspace'}</strong><small>{session ? session.owner.slice(0, 8) + '…' : 'Connect to submit'}</small></span><ChevronRight size={15} /></button>
      </div>
    </aside>
    <div className="main-shell">
      <header className="topbar"><div className="breadcrumbs">Workspace <ChevronRight size={13} /><strong>{view === 'workspace' ? lab.topic : views.find(item => item.id === view)?.title}</strong></div><div className="topbar-actions"><span className="version-label">JAVA / SPRING BOOT</span><a className="github-link" href="https://github.com/Mudit-vijay/Backend-Failure-Lab" target="_blank" rel="noreferrer">Source <ExternalLink size={13} /></a><span className="header-divider" /><button className={`connection-button ${session ? 'is-connected' : ''}`} onClick={() => setDialog(true)} disabled={busy}><span className={`connection-dot ${session ? 'connected' : ''}`} />{session ? 'Connected' : 'Connect'}<Link2 size={14} /></button></div></header>
      <main id="main-content" tabIndex={-1} className={view === 'workspace' ? 'workspace-main' : 'page-main'} onKeyDown={event => { if (view === 'workspace' && !dialog && (event.ctrlKey || event.metaKey) && event.key === 'Enter') { event.preventDefault(); submit(!!pending); } }}>
        {notice && <div className={`notice notice-${notice.type}`} role={notice.type === 'error' ? 'alert' : 'status'}>{notice.type === 'error' ? <CircleHelp size={18} /> : <Check size={18} />}<span>{notice.message}</span><button aria-label="Dismiss notification" onClick={() => setNotice(null)}><X size={16} /></button></div>}
        {pending && !busy && <div className="pending-banner"><RefreshCw size={18} /><div><strong>Keep this submission’s key.</strong><p>Retry sends the original code, even if you have edited more since then.</p></div><button className="button compact" onClick={() => submit(true)}>Retry submission</button><button className="icon-button" title="Download pending submission and retry key" aria-label="Download retry record" onClick={() => downloadFile(`${lab.id}-retry.json`, { idempotencyKey: pending.key, ...pending.payload })}><ArrowDownToLine size={17} /></button></div>}

        {view === 'labs' && <>
          <section className="hero"><div className="hero-copy"><div className="eyebrow"><span className="little-line" /> LEARN BY FIXING</div><h1>Good engineers<br />understand <em>failure.</em></h1><p>Step into a broken backend. Find the root cause.<br className="desktop-break" /> Build the fix that holds up when things get messy.</p><button className="button primary" onClick={openWorkspace}>Explore your first lab <ArrowRight size={17} /></button><span className="hero-footnote"><Terminal size={13} />Real Java projects. Real failure scenarios.</span></div><div className="scenario-card" aria-label="Example failure scenario"><div className="scenario-top"><div className="window-dots"><i /><i /><i /></div><span>the_retry_problem.java</span><Code2 size={15} /></div><div className="scenario-code"><span className="comment">// A customer retries checkout.</span><br /><span className="code-purple">POST</span> /orders<br /><span className="code-muted">Idempotency-Key:</span> <span className="code-green">"order-42"</span><br /><br /><span className="code-purple">POST</span> /orders <span className="comment">// same request</span><br /><span className="code-muted">Idempotency-Key:</span> <span className="code-green">"order-42"</span></div><div className="scenario-result"><span className="scenario-warning">!</span><div><strong>Two requests. Two orders.</strong><span>One bug worth understanding.</span></div><span className="scenario-corner">↳</span></div></div></section>
          <section className="facts-strip" aria-label="Library details"><div><Layers3 size={18} /><strong>1</strong><span>published lab</span></div><div><ListChecks size={18} /><strong>{lab.requirements.length}</strong><span>behavioral requirements</span></div><div><Braces size={18} /><strong>Java 21</strong><span>+ Spring Boot</span></div><div className="facts-last"><ShieldCheck size={18} /><span>Edit the logic.<br /><strong>Understand the system.</strong></span></div></section>
          <section className="library-section"><div className="section-heading"><div><p className="eyebrow">THE PRACTICE GROUND</p><h2>Choose your failure.</h2></div><label className="search-field"><Search size={16} /><input aria-label="Search labs" value={search} onChange={event => setSearch(event.target.value)} placeholder="Search labs or topics…" /></label></div><div className="filter-row"><button className="filter active" onClick={() => setSearch('')}>All labs <span>1</span></button><span className="filter-description">Start small. Go deep.</span></div>
            {visible ? <div className="lab-grid"><article className="lab-card"><div className="lab-card-top"><span className="lab-symbol"><GitBranch size={26} /></span><span className="difficulty"><i />{lab.difficulty}</span></div><div className="lab-number">LAB {lab.number} <span>/</span> {lab.topic.toUpperCase()}</div><h3>{lab.title}<span className="title-dot">.</span></h3><p>{lab.summary}</p><div className="tag-row"><span>Java 21</span><span>Spring Boot</span><span>Concurrency</span></div><div className="lab-card-footer"><span><Clock3 size={14} />{lab.duration}</span><button onClick={openWorkspace}>Open lab <ArrowRight size={16} /></button></div></article><aside className="approach-card"><span className="outline-icon"><Terminal size={26} /></span><p className="eyebrow">NOT ANOTHER TUTORIAL</p><h3>The bug is<br />the starting point.</h3><p>No blank canvas. No copy-paste walkthrough. Just an existing system, a clear contract, and a problem to solve.</p><button className="text-button" onClick={() => setView('guide')}>How the labs work <ArrowRight size={15} /></button><span className="approach-decoration" aria-hidden="true">{'{ }'}</span></aside></div> : <div className="empty-state"><Search size={26} /><h3>No matching labs</h3><p>Try “Java”, “idempotency” or clear your search.</p><button className="button" onClick={() => setSearch('')}>Clear search</button></div>}
          </section><footer className="page-footer"><span>Built by Mudit Vijay <span>·</span> Backend Failure Lab</span><span>Understanding comes from the fix.</span></footer>
        </>}

        {view === 'workspace' && <>
          <div className="workspace-heading"><div><button className="back-link" onClick={() => setView('labs')}><ArrowLeft size={14} />Lab library</button><h1>{lab.title}<span className="difficulty"><i />{lab.difficulty}</span></h1></div><div className="workspace-actions"><button className="button" onClick={download}><ArrowDownToLine size={16} /><span>My changes</span></button><button className="button primary" onClick={() => submit(false)} disabled={busy || !!pending}>{busy ? <LoaderCircle size={16} className="spin" /> : <Play size={15} fill="currentColor" />}{busy ? 'Submitting…' : session ? 'Submit to queue' : 'Connect to submit'}<kbd>Ctrl ↵</kbd></button></div></div>
          <div className="workspace-notice"><span className="connection-dot" /><strong>{session ? 'Submission mode' : 'Local preview'}</strong><span>{session ? 'Jobs can be queued and tracked. Live assessment results await worker integration.' : 'Explore and edit the starter. Connect your middleware when you’re ready to submit.'}</span></div>
          <section className="workbench"><aside className="file-panel"><div className="panel-heading"><FolderOpen size={15} />PROJECT FILES<span>{lab.files.length}</span></div><div className="project-folder"><ChevronDown size={13} /><FolderOpen size={14} />spring-idempotency</div><div className="file-list">{lab.files.map(item => { const edited = (drafts[item.path] ?? item.content) !== item.content; return <button key={item.path} className={`file-item ${file.path === item.path ? 'selected' : ''}`} onClick={() => setSelected(item.path)} title={item.path} aria-label={`Open ${item.path.split('/').at(-1)}${item.editable ? ', editable' : ', read only'}`} aria-pressed={file.path === item.path}>{item.path.endsWith('.java') ? <FileCode2 size={15} className="java-icon" /> : <FileText size={15} />}<span>{item.path.split('/').at(-1)}</span>{edited ? <i className="edited-dot" /> : !item.editable ? <LockKeyhole size={11} className="file-lock" /> : null}</button>; })}</div><div className="file-panel-foot"><span><i className="edited-dot" />{editableCount} editable files</span><p>Platform files are view-only.<br />Only changed logic is submitted.</p></div></aside>
            <div className="editor-panel"><div className="editor-tab-bar"><span className="editor-tab"><FileCode2 size={15} />{file.path.split('/').at(-1)}{content !== file.content && <i className="edited-dot" />}</span><div>{!file.editable && <span className="read-only"><LockKeyhole size={12} />Read only</span>}<button className="icon-button" onClick={reset} disabled={!file.editable || content === file.content} title="Reset current file" aria-label="Reset current file"><RotateCcw size={15} /></button></div></div><div className="file-breadcrumb" title={file.path}>{file.path.replaceAll('/', ' / ')}</div><div className="editor-wrap" data-testid="source-editor"><Suspense fallback={<div className="editor-loading">Loading Java editor…</div>}><SourceEditor key={`${lab.id}:${file.path}`} value={content} editable={file.editable} onChange={edit} label={`${file.path.split('/').at(-1)} source code`} /></Suspense></div><div className="editor-status"><span><span className="connection-dot connected" />{changes.length ? `${changes.length} changed ${changes.length === 1 ? 'file' : 'files'}` : 'Starter unchanged'}</span><span>{(bytes / 1024).toFixed(1)} KiB <i />UTF-8 <i />Java</span></div></div>
            <aside className="mission-panel"><div className="mission-tabs"><button className={missionTab === 'brief' ? 'active' : ''} onClick={() => setMissionTab('brief')}><BookOpen size={14} />Brief</button><button className={missionTab === 'checks' ? 'active' : ''} onClick={() => setMissionTab('checks')}><ListChecks size={14} />Requirements <span>{lab.requirements.length}</span></button></div><div className="mission-content">{missionTab === 'brief' ? <><p className="eyebrow">YOUR MISSION</p><h2>Make retries<br />safe.</h2><p>{lab.description}</p><div className="mission-callout"><GitBranch size={18} /><span>A request can happen twice.<br /><strong>The effect shouldn’t.</strong></span></div><h3>Where to start</h3><p>Inspect the controller, then follow the request into the editable business logic. Preserve the existing API and public methods.</p><div className="mission-meta"><span><FileCode2 size={14} />{editableCount} editable files</span><span><ListChecks size={14} />{lab.requirements.length} behavioral requirements</span><span><LockKeyhole size={14} />Build and assessment stay fixed</span></div><button className="hint-button" onClick={() => setShowHint(!showHint)} aria-expanded={showHint}><CircleHelp size={15} />Need a nudge?<ChevronDown size={14} /></button>{showHint && <ul className="hints">{lab.hints.map(hint => <li key={hint}>{hint}</li>)}</ul>}</> : <><p className="eyebrow">THE BEHAVIORAL CONTRACT</p><h2>What your fix<br />needs to do.</h2><p>These are requirements, not live test results.</p><Requirements lab={lab} /></>}</div></aside>
          </section><section className="submission-tray"><div className="tray-title"><Terminal size={16} /><strong>Submission activity</strong>{busy && <LoaderCircle className="spin" size={14} />}</div>{latest ? <div className="tray-job"><Status status={latest.status} /><code>{latest.id.slice(0, 8)}</code><span>{latest.status === 'QUEUED' ? 'Waiting for execution integration. No assessment has run.' : 'Expired before execution. You can create a new submission.'}</span><button className="text-button" onClick={() => setView('submissions')}>View details <ArrowRight size={14} /></button></div> : <p className="tray-empty">Your next fix starts here. Edits stay in this tab; download them before leaving.</p>}{pollError && <p className="poll-error" role="alert">Status update unavailable: {pollError}</p>}</section>
        </>}

        {view === 'submissions' && <><div className="page-heading"><p className="eyebrow">YOUR RECENT WORK</p><h1>My submissions<span className="title-dot">.</span></h1><p>Track the jobs accepted by your middleware in this session.</p></div><div className="submission-overview"><div><span>Total submissions</span><strong>{jobs.length.toString().padStart(2, '0')}</strong></div><div><span>In the queue</span><strong>{queued.toString().padStart(2, '0')}</strong></div><div><span>Assessment results</span><strong className="text-placeholder">Not connected</strong></div></div>{pollError && <div className="notice notice-error" role="alert"><CircleHelp size={18} /><span>Could not refresh status. Existing jobs are retained. {pollError}</span></div>}{jobs.length ? <div className="jobs-list">{jobs.map(job => <article className="job-card" key={job.id}><div className="job-row"><span className="lab-symbol small-symbol"><GitBranch size={19} /></span><div><strong>{lab.title}</strong><small><code>{job.id.slice(0, 8)}</code><span>·</span>{new Date(job.createdAt).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })}</small></div><Status status={job.status} /></div><p>{job.status === 'QUEUED' ? 'Accepted and waiting. Automated execution and result delivery are not connected yet.' : 'This queued job expired before execution. A new submission will use a new key.'}</p><JobDetails job={job} /></article>)}</div> : <div className="empty-state submissions-empty"><span className="empty-icon"><ListOrdered size={30} /></span><h2>No submissions yet.</h2><p>Open a lab, make your changes, and submit.<br />Your accepted jobs will show up here.</p><button className="button primary" onClick={openWorkspace}>Open the first lab <ArrowRight size={16} /></button></div>}</>}

        {view === 'guide' && <><div className="page-heading"><p className="eyebrow">A LITTLE CONTEXT</p><h1>Learn from the<br /><em>messy parts.</em></h1><p>Every lab starts with something broken. Your job is to understand why.</p></div><div className="guide-grid">{[{ icon: Search, title: 'Inspect the system.', body: 'Read the brief and browse the complete starter project. Follow a request through the controller, service and store.' }, { icon: FileCode2, title: 'Change the behavior.', body: 'Edit the approved business-logic files. Keep public APIs intact and use the behavioral requirements to guide your fix.' }, { icon: ListOrdered, title: 'Submit with confidence.', body: 'Connect your local middleware and submit an immutable snapshot. Retrying a failed response keeps the same code and key.' }].map((step, index) => <article key={step.title}><span className="guide-number">0{index + 1}</span><step.icon size={24} /><h2>{step.title}</h2><p>{step.body}</p></article>)}</div><div className="guide-callout"><ShieldCheck size={25} /><div><h3>A clear line between your code and the verdict.</h3><p>The local worker builds the whole project and checks behavior using a separate assessment process. Browser submissions can currently be queued and tracked; automated worker execution and result delivery are the next integration.</p></div></div><div className="guide-bottom"><p>Your edits and credentials stay in this tab’s memory.<br />Download your changes before refreshing or closing it.</p><button className="button primary" onClick={openWorkspace}>Get your hands on the code <ArrowRight size={17} /></button></div></>}
      </main>
    </div>
    <ConnectionDialog open={dialog} session={session} pending={pending} busy={busy} onClose={() => setDialog(false)} onConnect={connect} onDisconnect={disconnect} />
  </div>;
}
