## ADDED Requirements

### Requirement: HTTPS на стенде 8088

Стенд SHALL обслуживать портал по HTTPS на `vm-neshin-test.simbirsoft:8088` и выдавать сеансовые cookie с атрибутом `Secure`.

#### Scenario: Проверка HTTPS при доставке и откате

- **WHEN** на стенде с HTTPS разворачивают или восстанавливают релиз
- **THEN** проверка подтверждает доверенную цепочку и имя сертификата, HTTP 200 главной страницы и HTTP 401 защищённого API без сессии по HTTPS.
