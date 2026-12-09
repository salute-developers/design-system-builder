## ADDED Requirements

### Requirement: Автоматическая настройка офлайн-входа

Bootstrap SHALL обеспечивать user → offline_access, включать offline_access в роль realm по умолчанию и выдавать недостающую offline_access существующим пользовательским аккаунтам, сохраняя назначения. Service accounts MUST быть исключены из прямой выдачи роли пользователям; bootstrap MUST NOT добавлять user в общую роль по умолчанию.

#### Scenario: Новая установка
- **WHEN** bootstrap выполняется впервые
- **THEN** новые пользователи наследуют offline_access через роль realm по умолчанию

#### Scenario: Существующая установка
- **WHEN** пользователь не имеет offline_access, включая аккаунты за первой страницей
- **THEN** bootstrap добавляет ему offline_access, не выдаёт system_admin и не назначает роли напрямую service accounts

### Requirement: Передача ролей Figma-плагину

Bootstrap SHALL подключать roles как Default, offline_access как Optional, обеспечивать mapper realm roles для access token и разрешать user, offline_access, system_admin клиенту Figma с fullScopeAllowed=false. Bootstrap MUST создавать отсутствующие области и system_admin, не назначая административную роль пользователям.

#### Scenario: Восстановление клиента
- **WHEN** у существующего клиента отсутствуют области или разрешения ролей
- **THEN** bootstrap восстанавливает обязательные настройки и сохраняет дополнительные области, роли и свойства

#### Scenario: Повторный запуск
- **WHEN** bootstrap запускается повторно
- **THEN** обязательные настройки сохраняются без дубликатов

#### Scenario: Ошибка настройки прав
- **WHEN** Admin API отклоняет настройку областей или ролей
- **THEN** bootstrap завершается ошибкой без сообщения об успехе и без вывода секретов
