import { useEffect, useRef, useState } from 'react';
import { getCandidate, getCandidates } from '../api/staffCandidatesApi';
import {
  attachStaffingRequestCandidate, downloadStaffingRequestCandidateCv,
  getStaffingRequestCandidates, removeStaffingRequestCandidate,
} from '../api/staffStaffingRequestsApi';

const PAGE_SIZE = 8;

function CandidateSummary({ candidate, fileName }) {
  return <div className="staff-candidate-summary">
    <strong>{candidate.role}</strong>
    <p>{candidate.code}{candidate.grade && <> · {candidate.grade}</>}</p>
    {fileName && <p>{fileName}</p>}
  </div>;
}

export function StaffingCandidatePanel({ id, requestId, onVersion, text }) {
  const [snapshot, setSnapshot] = useState(null);
  const [loadingLinks, setLoadingLinks] = useState(true);
  const [linkAttempt, setLinkAttempt] = useState(0);
  const [query, setQuery] = useState('');
  const [search, setSearch] = useState({ q: '', page: 0 });
  const [results, setResults] = useState(null);
  const [loadingResults, setLoadingResults] = useState(false);
  const [selectedId, setSelectedId] = useState(null);
  const [selection, setSelection] = useState(null);
  const [loadingSelection, setLoadingSelection] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [refreshRequired, setRefreshRequired] = useState(false);
  const mutationLock = useRef(false);

  const linksLoaded = snapshot !== null;

  useEffect(() => {
    const controller = new AbortController();
    getStaffingRequestCandidates(requestId, { signal: controller.signal }).then(data => {
      if (controller.signal.aborted) return;
      setSnapshot(data);
      onVersion(requestId, data.version);
    }).catch(failure => {
      if (!controller.signal.aborted) setError(failure.status === 403 ? text.forbidden : text.error);
    }).finally(() => {
      if (!controller.signal.aborted) setLoadingLinks(false);
    });
    return () => controller.abort();
  }, [requestId, linkAttempt, onVersion, text]);

  useEffect(() => {
    if (!linksLoaded) return;
    const controller = new AbortController();
    setLoadingResults(true);
    getCandidates({ ...search, size: PAGE_SIZE, signal: controller.signal }).then(data => {
      if (!controller.signal.aborted) setResults(data);
    }).catch(() => {
      if (!controller.signal.aborted) setError(text.error);
    }).finally(() => {
      if (!controller.signal.aborted) setLoadingResults(false);
    });
    return () => controller.abort();
  }, [linksLoaded, search, text]);

  useEffect(() => {
    if (!selectedId) return;
    const controller = new AbortController();
    getCandidate(selectedId, { signal: controller.signal }).then(data => {
      if (controller.signal.aborted) return;
      setSelection(data);
      if (data.availability !== 'AVAILABLE') {
        setError(text.conflict);
        setRefreshRequired(true);
      }
    }).catch(() => {
      if (!controller.signal.aborted) {
        setSelectedId(null);
        setError(text.error);
        setLoadingSelection(false);
      }
    }).finally(() => {
      if (!controller.signal.aborted) setLoadingSelection(false);
    });
    return () => controller.abort();
  }, [selectedId, text]);

  function resetSelection() {
    setSelectedId(null);
    setSelection(null);
    setLoadingSelection(false);
  }

  function runSearch(q, page) {
    setResults(null);
    resetSelection();
    setError('');
    setNotice('');
    setSearch({ q, page });
  }

  function refresh() {
    setSnapshot(null);
    setLoadingLinks(true);
    setRefreshRequired(false);
    runSearch(query.trim(), 0);
    setLinkAttempt(attempt => attempt + 1);
  }

  function choose(candidate) {
    setError('');
    setNotice('');
    setSelection(null);
    setLoadingSelection(true);
    setSelectedId(candidate.id);
  }

  async function perform(action, message) {
    if (mutationLock.current) return;
    mutationLock.current = true;
    setBusy(true);
    setError('');
    setNotice('');
    try {
      const updated = await action();
      if (updated) {
        setSnapshot(updated);
        onVersion(requestId, updated.version);
        resetSelection();
        setNotice(message);
      }
    } catch (failure) {
      if (failure.status === 403) {
        setSnapshot(null);
        setResults(null);
        resetSelection();
        setError(text.forbidden);
      } else if (failure.status === 409 || failure.status === 404) {
        setRefreshRequired(true);
        resetSelection();
        setError(text.conflict);
      } else {
        setError(text.error);
      }
    } finally {
      mutationLock.current = false;
      setBusy(false);
    }
  }

  async function download(link) {
    const blob = await downloadStaffingRequestCandidateCv(requestId, link.id);
    const url = URL.createObjectURL(blob);
    const anchor = document.createElement('a');
    anchor.href = url;
    anchor.download = link.cvFileName;
    document.body.appendChild(anchor);
    anchor.click();
    anchor.remove();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  }

  const attached = new Set(snapshot?.items.map(link => link.candidateId));
  const controlsDisabled = busy || refreshRequired;

  return <section id={id} className="staff-candidate-panel" aria-label={text.title} aria-busy={busy || loadingLinks}>
    <div className="staff-candidate-panel-heading">
      <h3>{text.attached}</h3>
      <button className="secondary" type="button" disabled={busy || loadingLinks} onClick={refresh}>{text.refresh}</button>
    </div>
    {error && <p className="staff-error" role="alert">{error}</p>}
    {notice && <p className="staff-success" role="status">{notice}</p>}
    {loadingLinks && <p role="status">{text.loading}</p>}
    {snapshot && <>
      {snapshot.items.length === 0 && <p>{text.empty}</p>}
      {snapshot.items.length > 0 && <ul aria-label={text.attached} className="staff-candidate-panel-list">
        {snapshot.items.map(link => <li key={link.id}>
          <CandidateSummary candidate={link} fileName={link.cvFileName}/>
          <div className="staff-candidate-panel-actions">
            <button type="button" className="secondary" disabled={controlsDisabled}
              onClick={() => perform(() => download(link))}>{text.download}</button>
            <button type="button" className="danger" disabled={controlsDisabled} onClick={() => perform(
              () => removeStaffingRequestCandidate(requestId, link.id, snapshot.version), text.removed,
            )}>{text.remove}</button>
          </div>
        </li>)}
      </ul>}
      <form className="staff-candidate-panel-search" onSubmit={event => {
        event.preventDefault();
        runSearch(query.trim(), 0);
      }}>
        <label htmlFor={`${id}-search`}>{text.search}</label>
        <div>
          <input id={`${id}-search`} type="search" maxLength={200} value={query} disabled={controlsDisabled}
            onChange={event => setQuery(event.target.value)}/>
          <button type="submit" className="secondary" disabled={controlsDisabled}>{text.find}</button>
        </div>
      </form>
      {loadingResults && <p role="status">{text.loading}</p>}
      {results?.items.length === 0 && <p>{text.noResults}</p>}
      {results?.items.length > 0 && <ul aria-label={text.results} className="staff-candidate-panel-list">
        {results.items.map(candidate => <li key={candidate.id} className="staff-candidate-search-result">
          <CandidateSummary candidate={candidate}/>
          <button type="button" className="secondary" aria-expanded={candidate.id === selectedId}
            onClick={() => choose(candidate)} disabled={controlsDisabled || attached.has(candidate.id) || candidate.id === selectedId}>
            {text.choose}
          </button>
          {candidate.id === selectedId && <div className="staff-candidate-selection">
            {loadingSelection && <p role="status">{text.loading}</p>}
            {selection && (selection.cv?.id ? <>
              <p>{selection.cv.fileName}</p>
              <button type="button" className="primary" disabled={controlsDisabled}
                onClick={() => perform(() => attachStaffingRequestCandidate(requestId, {
                  candidateId: selection.id, cvId: selection.cv.id, expectedVersion: snapshot.version,
                }), text.added)}>{text.attach}</button>
            </> : <p>{text.missingCv}</p>)}
          </div>}
        </li>)}
      </ul>}
      {results?.total > PAGE_SIZE && <div className="staff-candidate-panel-actions">
        <button type="button" className="secondary" disabled={controlsDisabled || search.page === 0}
          onClick={() => runSearch(search.q, search.page - 1)}>{text.previous}</button>
        <button type="button" className="secondary" disabled={controlsDisabled || (search.page + 1) * PAGE_SIZE >= results.total}
          onClick={() => runSearch(search.q, search.page + 1)}>{text.next}</button>
      </div>}
    </>}
  </section>;
}
