import { useEffect, useRef, useState } from 'react';
import { StaffFrame } from './StaffLoginPage';
import { validCandidateFile } from './CandidateForm';
import {
  getStaffingDelivery, getStaffingDeliveryQueue, prepareStaffingDeliveryCv,
  removeStaffingDeliveryCv, sendStaffingDelivery, staffingDeliveryUrl,
} from '../api/staffStaffingRequestsApi';
import './StaffStaffingRequestsPage.css';

function DeliveryPanel({ request, onUpdate }) {
  const [selection, setSelection] = useState(null);
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const [confirming, setConfirming] = useState(false);
  const [attempt, setAttempt] = useState(0);
  const lock = useRef(false);

  useEffect(() => {
    const controller = new AbortController();
    getStaffingDelivery(request.id, controller.signal).then(result => {
      if (!controller.signal.aborted) setSelection(result);
    }).catch(() => {
      if (!controller.signal.aborted) setError('Не удалось загрузить состав подбора.');
    });
    return () => controller.abort();
  }, [request.id, attempt]);

  async function mutate(action) {
    if (lock.current) return;
    lock.current = true;
    setBusy(true);
    setError('');
    try {
      const updated = await action(selection.version);
      setSelection(updated);
      setConfirming(false);
      onUpdate(updated);
    } catch (failure) {
      if (failure.status === 409) {
        setSelection(null);
        setConfirming(false);
        setAttempt(value => value + 1);
        setError('Заявка изменилась. Проверьте обновлённый список.');
      } else {
        setError('Действие не выполнено. Проверьте файл и повторите попытку.');
      }
    } finally {
      lock.current = false;
      setBusy(false);
    }
  }

  const editable = selection?.status === 'SELECTION_COMPLETED';
  const base = staffingDeliveryUrl(request.id);
  return <section className="staff-candidate-panel" aria-label="Резюме для отправки" aria-busy={busy}>
    {error && <p className="staff-error" role="alert">{error}</p>}
    {!selection && (error ? <button className="secondary" onClick={() => {
      setError('');
      setAttempt(value => value + 1);
    }}>Обновить</button> : <p role="status">Загружаем резюме…</p>)}
    {selection && <>
      {editable && <p>Загрузите версии резюме, подготовленные для передачи партнёру.</p>}
      <ul className="staff-candidate-panel-list">
        {selection.originals.filter(original => editable || selection.copies.some(copy => copy.linkId === original.linkId))
          .map(original => {
            const copy = selection.copies.find(item => item.linkId === original.linkId);
            return <li key={original.linkId}>
              <div className="staff-candidate-file">
                {editable && original.fileName && <a href={`${base}/originals/${original.linkId}`}>Внутреннее CV · {original.fileName}</a>}
                {copy && <a href={`${base}/prepared/${copy.id}`}>{copy.fileName}</a>}
              </div>
              {editable && <div className="staff-candidate-panel-actions">
                <label>Партнёрская копия<input type="file" accept=".pdf,.docx" disabled={busy || confirming}
                  onChange={event => {
                    const file = event.target.files?.[0];
                    event.target.value = '';
                    if (!file) return;
                    if (!validCandidateFile(file)) {
                      setError('Выберите PDF или DOCX размером до 20 МБ.');
                      return;
                    }
                    mutate(version => prepareStaffingDeliveryCv(request.id, original.linkId, version, file));
                  }}/></label>
                {copy && <button className="secondary" disabled={busy || confirming}
                  onClick={() => mutate(version => removeStaffingDeliveryCv(request.id, original.linkId, version))}>Убрать копию</button>}
              </div>}
            </li>;
          })}
      </ul>
      {editable && <div className="staff-candidate-panel-actions staff-candidate-completion">
        {confirming ? <>
          <p>Партнёр получит подготовленные файлы ({selection.copies.length}).</p>
          <button className="primary" disabled={busy}
            onClick={() => mutate(version => sendStaffingDelivery(request.id, version))}>Подтвердить отправку</button>
          <button className="secondary" disabled={busy} onClick={() => setConfirming(false)}>Отмена</button>
        </> : <button className="primary" disabled={busy || !selection.copies.length}
          onClick={() => setConfirming(true)}>Отправить резюме партнёру</button>}
      </div>}
    </>}
  </section>;
}

export function StaffStaffingDeliveryPage({ session, onBack, onLogout }) {
  const allowed = (session.permissions ?? []).includes('staffing.cv.send');
  const [queue, setQueue] = useState(null);
  const [page, setPage] = useState(0);
  const [opened, setOpened] = useState(null);
  const [attempt, setAttempt] = useState(0);
  const [error, setError] = useState('');

  useEffect(() => {
    if (!allowed) return;
    let active = true;
    setQueue(null);
    setError('');
    getStaffingDeliveryQueue(page).then(result => {
      if (active) setQueue(result);
    }).catch(() => {
      if (active) setError('Не удалось загрузить очередь отправки.');
    });
    return () => { active = false; };
  }, [allowed, page, attempt]);

  return <StaffFrame workspace><div className="staff-staffing">
    <div className="staff-admin-top"><h1>Отправка резюме</h1>
      <button className="staff-secondary" onClick={onLogout}>Выйти</button></div>
    {!allowed && <p role="alert">Недостаточно прав для отправки резюме.</p>}
    {error && <><p className="staff-error" role="alert">{error}</p>
      <button className="secondary" onClick={() => setAttempt(value => value + 1)}>Обновить</button></>}
    {allowed && !queue && !error && <p role="status">Загружаем заявки…</p>}
    {queue?.items.length === 0 && <p>Заявок с завершённым подбором пока нет.</p>}
    <div className="staff-staffing-list">
      {queue?.items.map(request => <article className="staff-staffing-row" key={request.id}>
        <div className="staff-staffing-summary"><p className="staff-eyebrow">{request.number}</p>
          <h2>{request.title}</h2><p>{request.status === 'CV_SENT' ? 'Резюме отправлены' : 'Подбор завершён'}</p></div>
        <button className="secondary" aria-expanded={opened === request.id}
          onClick={() => setOpened(opened === request.id ? null : request.id)}>Резюме</button>
        {opened === request.id && <DeliveryPanel request={request} onUpdate={updated =>
          setQueue(current => ({ ...current, items: current.items.map(item => item.id === request.id
            ? { ...item, status: updated.status, version: updated.version } : item) }))}/>}
      </article>)}
    </div>
    {queue && queue.total > queue.size && <div className="staff-staffing-pagination">
      <span>Страница {page + 1} из {Math.ceil(queue.total / queue.size)}</span>
      <button className="secondary" disabled={page === 0} onClick={() => { setOpened(null); setPage(page - 1); }}>Предыдущая страница</button>
      <button className="secondary" disabled={(page + 1) * queue.size >= queue.total}
        onClick={() => { setOpened(null); setPage(page + 1); }}>Следующая страница</button>
    </div>}
    <button className="staff-back-link" onClick={onBack}>Вернуться в кабинет</button>
  </div></StaffFrame>;
}
