import { useEffect, useState } from 'react';
import { getPartnerEmailSettings, updatePartnerEmailSettings } from '../api/staffAccessApi';
import './PortalSettingsPage.css';

const counts = [
  ['QUEUED', 'Ожидают отправки'],
  ['SENDING', 'Отправляются'],
  ['ACCEPTED', 'Приняты SMTP.BZ'],
  ['CONFIGURATION', 'Ожидают настройки'],
  ['SUPPRESSED', 'Пропущены'],
  ['FAILED', 'Не отправлены'],
  ['UNCERTAIN', 'Требуют проверки'],
];

const outcomes = {
  ACCEPTED: 'Письмо принято SMTP.BZ',
  RATE_LIMITED: 'Достигнут лимит SMTP.BZ',
  CONFIGURATION_ERROR: 'SMTP.BZ отклонил параметры доступа',
  TEMPLATE_MISSING: 'Отсутствует опубликованный шаблон',
  TEMPORARY_FAILURE: 'Временная ошибка отправки',
  REJECTED: 'SMTP.BZ отклонил письмо',
  UNCERTAIN: 'SMTP.BZ не подтвердил результат',
  WORKER_INTERRUPTED: 'Отправка прервана, результат требует проверки',
};

export function PartnerEmailSettingsPage() {
  const [smtpBzKey, setSmtpBzKey] = useState('');
  const [settings, setSettings] = useState(null);
  const [draft, setDraft] = useState(null);
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [conflict, setConflict] = useState(false);
  const [error, setError] = useState('');
  const [saved, setSaved] = useState(false);
  const [request, setRequest] = useState({ replaceDraft: true });
  const busy = loading || saving;
  const secure = window.location.protocol === 'https:';

  useEffect(() => {
    const controller = new AbortController();
    setLoading(true);
    getPartnerEmailSettings(controller.signal).then(result => {
      if (controller.signal.aborted) return;
      setSettings(result);
      if (request.replaceDraft) {
        setDraft(result);
        setConflict(false);
      }
    }).catch(() => {
      if (!controller.signal.aborted) setError('Не удалось загрузить настройки почтовых уведомлений.');
    }).finally(() => {
      if (!controller.signal.aborted) setLoading(false);
    });
    return () => controller.abort();
  }, [request]);

  function change(field, value) {
    setDraft(current => ({ ...current, [field]: value }));
    setSaved(false);
  }

  function reload(replaceDraft) {
    if (replaceDraft) setSmtpBzKey('');
    setError('');
    setSaved(false);
    setRequest({ replaceDraft });
  }

  async function submit(event) {
    event.preventDefault();
    setSaving(true);
    setError('');
    setSaved(false);
    const { enabled, senderEmail, senderName, hourlyLimit, dailyLimit, version } = draft;
    try {
      const result = await updatePartnerEmailSettings({
        enabled, senderEmail, senderName, hourlyLimit: Number(hourlyLimit),
        dailyLimit: Number(dailyLimit), expectedVersion: version,
        ...(draft.portalUrl !== settings.portalUrl ? { portalUrl: (draft.portalUrl ?? '').trim() } : {}),
        ...(secure && smtpBzKey.trim() ? { smtpBzKey: smtpBzKey.trim() } : {}),
      });
      setSettings(result);
      setDraft(result);
      setSmtpBzKey('');
      setSaved(true);
    } catch (failure) {
      if (failure.code === 'SMTP_KEY_STORAGE_UNAVAILABLE') {
        setError('На сервере не настроено защищённое хранение ключа SMTP.BZ.');
      } else if (failure.code === 'SMTP_KEY_HTTPS_REQUIRED') {
        setError('Для сохранения ключа SMTP.BZ откройте портал по HTTPS.');
      } else if (failure.code === 'SMTP_KEY_INVALID') {
        setError('Проверьте ключ SMTP.BZ. Он должен содержать только печатные символы ASCII без пробелов.');
      } else if (failure.code === 'PORTAL_URL_INVALID') {
        setError('Укажите HTTPS-адрес портала без пути, параметров и фрагмента.');
      } else if (failure.status === 409) {
        setConflict(true);
        setError('Настройки изменились или серверная конфигурация неполная. Загрузите текущие настройки.');
      } else {
        setError(failure.status === 400
          ? 'Проверьте адрес отправителя и убедитесь, что суточный лимит не меньше часового.'
          : 'Не удалось сохранить настройки.');
      }
    } finally {
      setSaving(false);
    }
  }

  const configured = (settings?.apiKeyConfigured || (secure && smtpBzKey.trim())) && (settings?.portalUrlConfigured || draft?.portalUrl?.trim());
  return <section className="portal-settings">
    <h1>Почтовые уведомления</h1>
    {error && <p className="staff-error" role="alert">{error}</p>}
    {loading && <p role="status">Загружаем настройки…</p>}
    {!settings && !loading && <button className="secondary" onClick={() => reload(true)}>Повторить загрузку</button>}
    {draft && <>
      <form className="portal-mode-form" onSubmit={submit}>
        <fieldset disabled={busy || conflict}>
          <legend>Отправка через SMTP.BZ</legend>
          <p>Ключ SMTP.BZ: {settings.apiKeyConfigured ? 'настроен' : 'не настроен'}</p>
          <label className="field">
            <span>HTTPS-адрес для ссылок в письмах</span>
            <input type="url" maxLength={2048} autoComplete="off" aria-describedby="portal-email-url-help"
              value={draft.portalUrl ?? ''} onChange={event => change('portalUrl', event.target.value)}/>
          </label>
          <p id="portal-email-url-help">Очистите поле и сохраните настройки, чтобы использовать адрес сервера.</p>
          <label className="field">
            <span>Ключ SMTP.BZ</span>
            <input type="password" autoComplete="new-password" maxLength={512} disabled={!secure}
              aria-describedby={secure ? undefined : 'smtp-key-https'}
              value={smtpBzKey} onChange={event => {
                setSmtpBzKey(event.target.value);
                setSaved(false);
              }}/>
          </label>
          {!secure && <p id="smtp-key-https">Для ввода ключа откройте портал по HTTPS.</p>}
          <label className="portal-email-toggle">
            <input type="checkbox" checked={draft.enabled} disabled={!configured && !draft.enabled}
              onChange={event => change('enabled', event.target.checked)}/>
            Включить отправку писем
          </label>
          <label className="field"><span>Email отправителя</span><input type="email" autoComplete="off"
            maxLength={254} required={draft.enabled} value={draft.senderEmail} onChange={event => change('senderEmail', event.target.value)}/></label>
          <label className="field"><span>Имя отправителя</span><input maxLength={120} required={draft.enabled}
            value={draft.senderName} onChange={event => change('senderName', event.target.value)}/></label>
          <label className="field"><span>Лимит в час</span><input type="number" min={1} max={1000000} required
            value={draft.hourlyLimit} onChange={event => change('hourlyLimit', event.target.value)}/></label>
          <label className="field"><span>Лимит в сутки</span><input type="number" min={1} max={1000000} required
            value={draft.dailyLimit} onChange={event => change('dailyLimit', event.target.value)}/></label>
        </fieldset>
        <button className="primary" type="submit" disabled={busy || conflict}>{saving ? 'Сохраняем…' : 'Сохранить настройки'}</button>
        {conflict && <button className="secondary" type="button" disabled={busy} onClick={() => reload(true)}>Загрузить текущие настройки</button>}
        {saved && <p role="status">Настройки сохранены.</p>}
      </form>
      <section className="portal-email-status">
        <h2>Очередь писем</h2>
        <dl>{counts.map(([state, label]) => <div key={state}><dt>{label}</dt><dd>{settings.counts[state] ?? 0}</dd></div>)}</dl>
        {settings.lastOutcome && <p>{outcomes[settings.lastOutcome]}</p>}
        <button className="secondary" type="button" onClick={() => reload(false)} disabled={busy}>Обновить состояние</button>
      </section>
    </>}
  </section>;
}
