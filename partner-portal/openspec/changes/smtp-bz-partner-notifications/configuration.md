# Настройка отправки

1. В SMTP.BZ подтвердите домен отправителя. Передайте ключ через секрет окружения `SMTP_BZ_API_KEY`; backend использует его только в заголовке `Authorization` по HTTPS.
2. Задайте внешний HTTPS-адрес портала в `PARTNER_NOTIFICATIONS_PORTAL_URL`, например `https://partners.example.test`.
3. Утвердите и опубликуйте шаблоны через «Тексты регистрации» для нужных локалей RU, KZ и EN. Шаблон состоит из обычного текста темы и тела. Портал экранирует их и добавляет ссылку отдельно.
4. Войдите системным администратором, откройте «Администрирование» → «Почтовые уведомления», укажите адрес и имя отправителя, проверьте лимиты и включите канал. Для FREE начальные лимиты портала составляют 100 попыток за час и 500 за сутки. Отдельная квота аккаунта SMTP.BZ продолжает действовать.

Для каждой локали нужен общий ключ `notifications.email.link` и ключи `notifications.email.<событие>.subject` и `notifications.email.<событие>.body`.

| Событие | Суффикс |
| --- | --- |
| Подача, повторная подача и решение по регистрации | `registration_submitted`, `registration_resubmitted`, `registration_approved`, `registration_rejected`, `registration_changes_requested` |
| Создание, статус и ответ по лиду | `lead_created`, `lead_qualification`, `lead_duplicate_review`, `lead_in_work`, `lead_won`, `lead_lost`, `lead_rejected`, `lead_public_reply` |
| Создание и изменение видимого состояния заявки на подбор | `staffing_created`, `staffing_in_selection`, `staffing_returned`, `staffing_cv_sent` |
| Безопасность аккаунта | `api_key_created`, `api_key_revoked`, `contact_email_changed` |

Текущий переход завершает подбор и одновременно открывает партнёру резюме. Для него очередь создаёт одно письмо `staffing_cv_sent`.

«Приняты SMTP.BZ» означает успешный ответ API. Окончательный статус доставки доступен в журнале провайдера. Поле `tag` у провайдера соответствует идентификатору записи в `partner_email_outbox`. При неопределённом результате сопоставьте запись с журналом SMTP.BZ перед решением об отправке.

[Контракт SMTP.BZ](https://docs.smtp.bz/ui/) · [Тарифы SMTP.BZ](https://smtp.bz/price)
