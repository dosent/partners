import { useEffect, useRef, useState } from 'react';
import { CaretDown } from '@phosphor-icons/react';
import { getStaffSession, logoutStaff } from '../api/staffAccessApi';
import { PartnerEmailSettingsPage } from './PartnerEmailSettingsPage';
import { PortalSettingsPage } from './PortalSettingsPage';
import { RegistrationContentPage } from './RegistrationContentPage';
import { StaffAccessPendingPage } from './StaffAccessPendingPage';
import { StaffCandidatesPage } from './StaffCandidatesPage';
import { StaffLeadManagementPage } from './StaffLeadManagementPage';
import { StaffLoginPage } from './StaffLoginPage';
import { StaffModerationPage } from './StaffModerationPage';
import { StaffRoleManagementPage } from './StaffRoleManagementPage';
import { StaffStaffingRequestsPage } from './StaffStaffingRequestsPage';
import './StaffPortal.css';

const sectionGroups = [
  {
    label: 'Работа',
    sections: [
      { path: '/staff/candidates', label: 'Кандидаты', permission: 'candidate.manage', Page: StaffCandidatesPage },
      { path: '/staff/leads', label: 'Обработка лидов', permission: 'lead.manage', Page: StaffLeadManagementPage },
      { path: '/staff/staffing-requests', label: 'Заявки на специалистов', permission: 'staffing.request.manage', Page: StaffStaffingRequestsPage },
      { path: '/staff/moderation', label: 'Заявки партнёров', permission: 'partner.application.read', Page: StaffModerationPage },
    ],
  },
  {
    label: 'Администрирование',
    sections: [
      { path: '/staff/registration-content', label: 'Тексты регистрации', permission: 'localization.manage', Page: RegistrationContentPage },
      { path: '/staff/settings', label: 'Настройки портала', permission: 'portal.mode.manage', Page: PortalSettingsPage },
      { path: '/staff/email-notifications', label: 'Почтовые уведомления', permission: 'partner.email.manage', Page: PartnerEmailSettingsPage },
      { path: '/staff/access/roles', label: 'Управление доступом', permission: 'staff.access.manage', Page: StaffRoleManagementPage },
    ],
  },
];

const sections = sectionGroups.flatMap(group => group.sections);

export function StaffPortal() {
  const [path, setPath] = useState(window.location.pathname);
  const [session, setSession] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [menuOpen, setMenuOpen] = useState(false);
  const [loggingOut, setLoggingOut] = useState(false);
  const workspace = useRef(null);

  useEffect(() => {
    const onPop = () => {
      setPath(window.location.pathname);
      setMenuOpen(false);
    };
    window.addEventListener('popstate', onPop);
    return () => window.removeEventListener('popstate', onPop);
  }, []);

  useEffect(() => {
    let active = true;
    getStaffSession()
      .then(value => { if (active) setSession(value); })
      .catch(() => { if (active) setSession(null); })
      .finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, []);

  const availableGroups = sectionGroups.map(group => ({
    ...group,
    sections: group.sections.filter(section => session?.permissions?.includes(section.permission)),
  })).filter(group => group.sections.length);
  const requestedSection = sections.find(section => section.path === path);
  const section = requestedSection ?? availableGroups[0]?.sections[0];
  const canOpenSection = session?.permissions?.includes(section?.permission);
  const SectionPage = canOpenSection ? section.Page : null;

  useEffect(() => {
    if (session?.accessState !== 'ACTIVE' || requestedSection) return;
    const target = section?.path ?? '/staff';
    if (path === target) return;
    window.history.replaceState({}, '', target);
    setPath(target);
  }, [session, requestedSection, section, path]);

  function navigate(target, replace = false) {
    if (target !== path) {
      window.history[replace ? 'replaceState' : 'pushState']({}, '', target);
      setPath(target);
    }
    setMenuOpen(false);
  }

  function acceptSession(value) {
    setSession(value);
    setError('');
    if (value.accessState === 'ACCESS_PENDING') navigate('/staff/access/pending', true);
  }

  async function refreshSession() {
    setLoading(true);
    setError('');
    try {
      setSession(await getStaffSession());
    } catch (requestError) {
      setError(requestError.message);
    } finally {
      setLoading(false);
    }
  }

  async function refreshOwnRoles() {
    const updated = await getStaffSession();
    setSession(updated);
    return updated.permissions.includes('staff.access.manage');
  }

  async function signOut() {
    setLoggingOut(true);
    try {
      await logoutStaff();
    } catch (requestError) {
      setError(requestError.message);
    } finally {
      setSession(null);
      navigate('/staff/login', true);
      setLoggingOut(false);
    }
  }

  function openSection(event, target) {
    if (event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
    event.preventDefault();
    navigate(target);
    workspace.current?.focus();
    window.scrollTo(0, 0);
  }

  if (loading) return <div className="staff-loading" role="status">Проверяем доступ…</div>;
  if (!session) return <StaffLoginPage onAuthenticated={acceptSession}/>;
  if (session.accessState === 'ACCESS_PENDING') {
    return <StaffAccessPendingPage session={session} onRecheck={refreshSession} onLogout={signOut} loading={loading} error={error}/>;
  }

  return <div className="staff-app staff-cabinet">
    <aside className="staff-cabinet-sidebar">
      <a className="staff-brand" href="/" aria-label="SimbirSoft. Партнёрский портал">
        <img src="/assets/logo.svg" alt=""/>
        <span>Партнёрский портал</span>
      </a>
      {availableGroups.length > 0 && <button className="staff-cabinet-toggle secondary" type="button"
        aria-expanded={menuOpen} aria-controls="staff-cabinet-menu" onClick={() => setMenuOpen(!menuOpen)}>
        Разделы <CaretDown size={16} aria-hidden="true"/>
      </button>}
      <div id="staff-cabinet-menu" className="staff-cabinet-menu" data-collapsible={availableGroups.length > 0} data-open={menuOpen}>
        {availableGroups.length > 0 && <nav aria-label="Разделы кабинета">
          {availableGroups.map(group => <section key={group.label} className="staff-cabinet-group">
            <h2>{group.label}</h2>
            <ul>{group.sections.map(item => <li key={item.path}>
              <a href={item.path} aria-current={section === item ? 'page' : undefined}
                onClick={event => openSection(event, item.path)}>{item.label}</a>
            </li>)}</ul>
          </section>)}
        </nav>}
        <div className="staff-cabinet-account">
          <strong>{session.username}</strong>
          <button type="button" className="staff-secondary" onClick={signOut} disabled={loggingOut}>
            {loggingOut ? 'Выходим…' : 'Выйти'}
          </button>
        </div>
      </div>
    </aside>
    <main className="staff-main staff-workspace" ref={workspace} tabIndex={-1}>
      {SectionPage ? <SectionPage session={session} onOwnRolesSaved={refreshOwnRoles}/>
        : requestedSection ? <section><h1>Недостаточно прав</h1><p className="staff-intro">Этот раздел недоступен вашей учётной записи.</p></section>
        : <section><h1>Нет доступных разделов</h1><p className="staff-intro">Для вашей учётной записи пока не назначены разделы портала.</p></section>}
    </main>
  </div>;
}
