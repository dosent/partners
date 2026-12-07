import { useEffect, useState } from 'react';
import { getPublicPortalMode } from '../api/staffAccessApi';
import { CampaignLandingPage } from './CampaignLandingPage';

export function PublicPortalEntry({ path, renderPartnerEntry }) {
  const [mode, setMode] = useState(null);
  const [failed, setFailed] = useState(false);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    getPublicPortalMode(controller.signal).then(result => {
      if (controller.signal.aborted) return;
      if (result.mode !== 'LANDING' && result.mode !== 'PORTAL') {
        setFailed(true);
        return;
      }
      if (result.mode === 'LANDING' && path === '/registration') {
        window.history.replaceState(null, '', '/');
      }
      setMode(result.mode);
    }).catch(() => {
      if (!controller.signal.aborted) setFailed(true);
    });
    return () => controller.abort();
  }, [path, attempt]);

  if (failed) return <section className="registration-state">
    <p role="alert">Не удалось загрузить главную страницу.</p>
    <button className="secondary" onClick={() => { setFailed(false); setAttempt(value => value + 1); }}>Повторить</button>
    <a className="secondary" href="/staff/login">Вход для сотрудников</a>
  </section>;
  if (!mode) return <div className="registration-state" role="status">Загружаем портал…</div>;
  if (mode === 'LANDING') return <CampaignLandingPage/>;
  return renderPartnerEntry();
}
