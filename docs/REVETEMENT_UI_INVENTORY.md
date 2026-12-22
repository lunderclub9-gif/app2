# REVÊTEMENT — UI inventory and preservation map

Source of truth: repository source on the redesign branch, not the external visual reference.
Reviewed baseline: `main` commit `0ad73941d89e0e888cc254f25482a95b1e09e9de`.
Redesign branch: `feature/revetement-dark-reference-redesign`.

## Windows desktop (WPF)

| Existing destination (Tag) | Visible label | Actual purpose and primary data |
|---|---|---|
| DASHBOARD | Tableau de bord | Local business summary; issued/paid invoice totals and collection rate; operational counts; sync/outbox state |
| SEARCH | Recherche globale | Search across existing records |
| EMPLOYEES | Employés | Employee records, job/department and expiry-related data |
| VEHICLES | Véhicules | Registration, mileage, assigned employee, insurance/inspection/maintenance dates and expenses |
| EQUIPMENT | Équipements | Machinery records, condition, location, assignment and maintenance |
| CONTRACTS | Contrats | Company contracts, parties, terms, renewal and expiry |
| DOCUMENTS | Documents | Local attachments, metadata, integrity verification/open/import |
| TASKS | Tâches | Task owner, priority, status and due date |
| APPOINTMENTS | Agenda / RDV | Schedule, location, assignee, recurrence and duration |
| REMINDERS | Rappels | Derived reminders, read/snooze state and local notifications |
| INVENTORY | Stock & Mouvements | Stock items, thresholds and movement history |
| INVOICES | Factures DZD | HT/discount/TVA/TTC, payment state and PDF export |
| TRASH | Corbeille | Reversible deletion and restore/permanent-delete actions subject to role |
| BACKUPS | Sauvegardes V3 | Encrypted portable backup records, verification and restore |
| SETTINGS | Paramètres & Sync | Company preferences, theme, notifications, sync, devices, accounts/security, conflicts and audit |

All 15 destinations and their existing `Tag`, click handlers, view names and command destinations are retained.

## Android (Kotlin / Jetpack Compose)

Primary mobile navigation remains purpose-built for mobile: `Tableau` (DASHBOARD), `Modules` (MODULES), `Tâches` (OPERATIONS) and `Réglages` (SETTINGS_SYNC). Compact phones retain the Material bottom navigation bar; wider windows retain NavigationRail.

Existing screen routes and responsibilities:
- `AuthScreen`: sign-in, workspace registration and pairing continuation.
- `DashboardScreen`: existing business/finance indicators, task status distribution, asset volumes, reminders, appointments and audit activity.
- `ModulesHubScreen`: navigation to the actual business and system modules.
- `EmployeesScreen`: employee records and employee-related task/document context.
- `FleetEquipmentScreen`: vehicles and equipment, maintenance/assignment information.
- `ContractsDocumentsScreen`: contracts and attachments, import and SHA-256 integrity verification.
- `OperationsScreen`: tasks and appointments, list/timeline preferences and recurrence.
- `InventoryScreen`: stock item CRUD and stock movement history.
- `InvoicesScreen`: invoice create/edit, calculations and PDF export.
- `SearchScreen`: global record search.
- `RemindersNotificationsScreen`: local reminders, mark-read and snooze.
- `TrashScreen`: restore and role-gated permanent deletion.
- `SettingsSyncScreen`: theme, company settings, cloud sync, pairing/device approval, conflict resolution, backup/restore, diagnostics and logout.

## Local persistence entities and relationships

The existing local database contains `companies`, `user_accounts`, `connected_devices`, `employees`, `vehicles`, `equipment`, `contracts`, `doc_attachments`, `tasks`, `appointments`, `stock_items`, `stock_movements`, `invoices`, `reminder_states`, `sync_outbox`, `sync_conflicts`, `sync_server_versions`, `audit_logs` and `backup_records`.

Business records are scoped by company ID; user accounts and connected devices carry company/user identity. Stock movements refer to stock items. Tasks and appointments store assignee names rather than a separate employee foreign-key object. Documents store linked-entity type/name metadata. The current schema does not define separate customer, product-catalogue, sales-order or project/worksite modules; none are introduced by this redesign.

## Dashboard data contract

Dashboard metrics are derived from existing local collections and ViewModel properties only: invoice totals and paid totals, employee/vehicle/equipment/contract counts, open tasks, upcoming appointments, low-stock count, unread reminders, pending outbox/sync state, task status distribution, resource volumes, upcoming reminders/appointments and recent audit entries. Existing empty states remain when collections contain no data.

## Preservation boundaries

This is a presentation-only branch. No database entities, columns, migrations, business rules, authentication/session behavior, sync protocol, permissions, backup format or production services are changed. Existing navigation tags, route enum values, Compose test tags, WPF click handlers, ViewModel commands and screen callbacks remain the functional contract.
