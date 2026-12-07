import { ArrowRight } from '@phosphor-icons/react';
import './CampaignLandingPage.css';

const recommendationEmail = 'partner@simbirsoft.com';

export function CampaignLandingPage() {
  return <div className="campaign">
    <header className="campaign-header campaign-container">
      <a href="/" aria-label="SimbirSoft, главная"><img src="/assets/logo.svg" alt="SimbirSoft"/></a>
      <a href="/staff/login">Вход для сотрудников</a>
    </header>

    <main className="campaign-container">
      <section className="campaign-hero">
        <div>
          <h1>Есть контакт</h1>
          <p className="campaign-subtitle">Хорошее знакомство — на пользу всем</p>
          <p>Клиенту — ИТ-команда для его задачи. SimbirSoft — возможность начать или расширить проект. Вам — вознаграждение при выполнении условий программы.</p>
        </div>
        <img src="/assets/campaign-hero.webp" alt="" width="1100" height="733"/>
      </section>

      <section className="campaign-rewards" aria-label="Вознаграждение по программе">
        <article>
          <h2>Новый клиент</h2>
          <p className="campaign-amount">100 000 ₽</p>
          <p>Компания или ИП, с которыми SimbirSoft раньше не заключала договоров и сейчас не ведёт переговоры.</p>
        </article>
        <article>
          <h2>Действующий клиент</h2>
          <p className="campaign-amount">50 000 ₽</p>
          <p>Компания или ИП, с которыми SimbirSoft уже сотрудничала и для которых вы предложили дополнительные услуги или новый проект.</p>
        </article>
        <p className="campaign-reward-note">Вознаграждение выплачивается при выполнении условий программы. Суммы включают НДФЛ.</p>
      </section>

      <section className="campaign-process" aria-labelledby="campaign-process-title">
        <h2 id="campaign-process-title">Как отправить рекомендацию</h2>
        <ol>
          <li>Определите, кому в компании можно предложить услуги SimbirSoft. Подойдёт прямой контакт человека, который принимает решения по ИТ-проектам.</li>
          <li>Объясните, кому и зачем передаёте контактные данные, и получите согласие на их передачу.</li>
          <li>Укажите в письме свои ФИО и контакты, название компании или ИП, ФИО, должность и прямые контакты представителя, как вы их получили и какая задача стоит перед клиентом.</li>
        </ol>
      </section>

      <div className="campaign-actions">
        <a className="primary" href={`mailto:${recommendationEmail}?subject=${encodeURIComponent('Рекомендация клиента для SimbirSoft')}`}>
          Отправить рекомендацию <ArrowRight size={20} aria-hidden="true"/>
        </a>
        <span className="campaign-email">{recommendationEmail}</span>
        <a href="#campaign-terms">Условия программы</a>
      </div>

      <section id="campaign-terms" className="campaign-terms" aria-labelledby="campaign-terms-title">
        <h2 id="campaign-terms-title">Условия программы</h2>
        <p className="campaign-terms-intro">Краткое изложение правил участия в программе «Приведи клиента» АО «СимбирСофт».</p>
        <dl>
          <div>
            <dt>Кто может участвовать</dt>
            <dd>Физические лица старше 18 лет с гражданством и налоговым резидентством РФ, зарегистрированные и постоянно проживающие в России, с ИНН, СНИЛС и расчётным счётом в российском банке. Участие закрыто для сотрудников SimbirSoft, их супругов и родственников, а также лиц, действующих по поручению, в интересах или при содействии сотрудников.</dd>
          </div>
          <div>
            <dt>Какие рекомендации рассматриваются</dt>
            <dd>Вы знакомы с представителем клиента напрямую или через других людей либо он сам обратился к вам. Нужен персональный контакт с согласия представителя. Запрос клиента или расширение проекта ещё не должны быть в работе у SimbirSoft. Если несколько участников рекомендуют одного клиента, приоритет определяется по времени получения письма.</dd>
          </div>
          <div>
            <dt>Когда выплачивается вознаграждение</dt>
            <dd>
              <p>С новым клиентом заключается коммерческий договор. За два календарных месяца подряд с начала работ команда выполняет не менее 320 часов работы, а клиент полностью оплачивает оказанные услуги.</p>
              <p>С действующим клиентом объём работ закрепляется договором, дополнительным соглашением или другим двусторонним документом. К проекту подключается как минимум один дополнительный сотрудник. Увеличенный объём сохраняется два календарных месяца подряд, клиент полностью оплачивает работы, а прирост трудозатрат составляет не менее 320 часов.</p>
              <p>После выполнения условий SimbirSoft связывается с участником для заключения договора на оказание услуг. НДФЛ удерживается из суммы вознаграждения.</p>
            </dd>
          </div>
        </dl>
      </section>
    </main>
    <footer className="campaign-footer campaign-container">© SimbirSoft</footer>
  </div>;
}
