import { useEffect, useState } from 'react';
import { getAdminPortalMode, updatePortalMode } from '../api/staffAccessApi';
import { StaffFrame } from './StaffLoginPage';
import './PortalSettingsPage.css';

const options = [
  ['LANDING', 'Лендинг', 'Посетителям видна страница «Есть контакт». На портал входят только сотрудники.'],
  ['PORTAL', 'Партнёрский портал', 'Партнёрам доступны регистрация, вход через Яндекс ID и кабинет.'],
];

export function PortalSettingsPage({ onBack, onLogout }) {
  const [setting, setSetting] = useState(null);
  const [mode, setMode] = useState('');
  const [attempt, setAttempt] = useState(0);
  const [error, setError] = useState('');
  const [saved, setSaved] = useState(false);
  const [saving, setSaving] = useState(false);
  const [conflict, setConflict] = useState(false);

  useEffect(() => {
    const controller = new AbortController();
    getAdminPortalMode(controller.signal).then(result => {
      if (controller.signal.aborted) return;
      setSetting(result);
      setMode(result.mode);
    }).catch(() => {
      if (!controller.signal.aborted) setError('Не удалось загрузить режим портала.');
    });
    return () => controller.abort();
  }, [attempt]);

  function reload() {
    setSetting(null);
    setError('');
    setConflict(false);
    setAttempt(value => value + 1);
  }

  async function save(event) {
    event.preventDefault();
    setSaving(true);
    setSaved(false);
    setError('');
    try {
      const result = await updatePortalMode(mode, setting.version);
      setSetting(result);
      setMode(result.mode);
      setSaved(true);
    } catch (requestError) {
      const changed = requestError.status === 409;
      setConflict(changed);
      setError(changed
        ? 'Режим уже изменился. Загрузите текущую настройку и повторите выбор.'
        : 'Не удалось сохранить режим портала. Попробуйте ещё раз.');
    } finally {
      setSaving(false);
    }
  }

  return <StaffFrame>
    <section className="staff-card portal-settings">
      <div className="portal-settings-nav">
        <button className="secondary" onClick={onBack}>К разделам</button>
        <button className="secondary" onClick={onLogout}>Выйти</button>
      </div>
      <h1>Настройки портала</h1>
      {error && <p className="staff-error" role="alert">{error}</p>}
      {(!setting && error || conflict) && <button className="secondary" onClick={reload}>Загрузить текущий режим</button>}
      {!setting && !error && <p role="status">Загружаем настройки…</p>}
      {setting && <form onSubmit={save} className="portal-mode-form">
        <fieldset disabled={saving || conflict}>
          <legend>Режим портала</legend>
          {options.map(([value, name, description]) => <div key={value} className="portal-mode-option">
            <label>
              <input type="radio" name="portal-mode" value={value}
                checked={mode === value} onChange={() => { setMode(value); setSaved(false); }}
                aria-describedby={`portal-mode-description-${value}`}/>
              {name}
            </label>
            <p id={`portal-mode-description-${value}`}>{description}</p>
          </div>)}
        </fieldset>
        <button className="primary" type="submit" disabled={saving || conflict || setting.mode === mode}>
          {saving ? 'Сохраняем…' : 'Сохранить режим'}
        </button>
        {saved && <p role="status">Режим сохранён.</p>}
      </form>}
    </section>
  </StaffFrame>;
}
