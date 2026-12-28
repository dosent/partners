import { useState } from 'react';
import { uploadCandidateExchange } from '../api/staffCandidatesApi.js';

export function CandidateExchangeImport({ text, onImported }) {
  const [file, setFile] = useState(null);
  const [receipt, setReceipt] = useState(null);
  const [busy, setBusy] = useState(false);
  const [failed, setFailed] = useState(false);

  async function upload(event) {
    event.preventDefault();
    if (!file || busy) return;
    setBusy(true);
    setFailed(false);
    setReceipt(null);
    try {
      setReceipt(await uploadCandidateExchange(file));
      onImported();
    } catch {
      setFailed(true);
    } finally {
      setBusy(false);
    }
  }

  function download() {
    const url = URL.createObjectURL(receipt.blob);
    const anchor = document.createElement('a');
    anchor.href = url;
    anchor.download = receipt.filename;
    anchor.click();
    window.setTimeout(() => URL.revokeObjectURL(url), 1000);
  }

  return <form className="staff-card" onSubmit={upload}>
    <label>
      {text.choose} (.pex)
      <input type="file" accept=".pex" disabled={busy} onChange={event => {
        setFile(event.target.files?.[0] ?? null);
        setReceipt(null);
        setFailed(false);
      }}/>
    </label>
    <button type="submit" disabled={!file || busy}>{busy ? text.loading : text.exchangeUpload}</button>
    {receipt && <button type="button" onClick={download}>{text.exchangeReceipt}</button>}
    {failed && <p role="alert">{text.error}</p>}
  </form>;
}
