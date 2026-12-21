# COMPANY GUARD V2 — Rapport de refonte UI/UX « Horizon Ardoise » & Formulaires intelligents

## 1. Identité visuelle unifiée (« Horizon Ardoise »)

Remplacement complet de l'ancienne palette bleu marine saturée par un système architectural cohérent **Android + Windows** avec sélecteur persistant **3 modes** (`Clair` / `Sombre` / `Système`).

| Token | Sombre (*Carbon-Slate*) | Clair (*Architectural Daylight*) |
| --- | --- | --- |
| Fond principal (`BgPrimary`) | `#0D1117` | `#F4F6FA` |
| Barre latérale (`BgSidebar`) | `#121720` | `#ECEFF5` |
| Surface carte (`BgSurface`) | `#161C26` | `#FFFFFF` |
| Surface alternative (`BgSurfaceAlt`) | `#1C2432` | `#F0F3F9` |
| Bordure subtile (`BorderSubtle`) | `#2B3649` | `#D2DAE6` |
| Texte principal (`TextPrimary`) | `#E6ECF5` | `#141C2B` |
| Texte secondaire (`TextMuted`) | `#8F9DB2` | `#556277` |
| Accent principal (`AccentBlue`) | `#4F8EF7` | `#1E5ED6` |
| Succès (`AccentSuccess`) | `#22C58B` | `#0E8F63` |
| Avertissement (`AccentWarning`) | `#F0A53A` | `#C4730A` |
| Danger (`AccentDanger`) | `#F05E69` | `#C93240` |
| Information (`AccentInfo`) | `#4DB8EE` | `#027AA8` |

## 2. Formulaires intelligents & fiches détaillées (Android & Windows)

- **Android (`SmartFormComponents.kt`, `FormValidators.kt`, `StructuredMetadata.kt`)** :
  - `SmartFormDialog` avec sections groupées, validation française inline, protection contre la perte de modifications non enregistrées, sélecteurs réels `DatePickerDialog` et `TimePicker`, `ExposedDropdownMenuBox`, segments, interrupteurs.
  - `UniversalViewSwitcher` persistant par module (`Cartes` / `Liste` / `Kanban` / `Chronologie` / `Grille`).
  - `RecordDetailDialog` complet pour chaque entité (employés, véhicules, équipements, contrats, documents avec SHA-256, tâches, rendez-vous, articles de stock, factures).
  - Facturation dynamique multi-lignes avec calcul décimal exact `HT / Remise / TVA / TTC` en temps réel.
  - Aucune migration destructive : schéma Room v2, sauvegardes `COMPANY_GUARD_ENC_V3` et synchronisation serveur préservés.
- **Windows (`Views/FormDialogs.cs`, `Views/DisplayConverters.cs`, `Views/MainWindow.xaml`, `Views/MainWindow.xaml.cs`, `App.xaml.cs`)** :
  - Remplacement de tous les bandeaux de saisie inline (`WrapPanel`) par des dialogues modaux structurés (**Ajout / Édition / Fiche détaillée**) pour les 9 modules métiers.
  - Colonnes `DataGrid` **explicitement déclarées en français** (`AutoGenerateColumns="False"`) : dates/heures formatées, montants `DA`, tailles de fichiers, masquage des identifiants techniques UUID et métadonnées internes.
  - Protection des modifications non enregistrées à la fermeture (`Closing`) et validation inline en français.
  - Facturation WPF avec ajout/suppression dynamique de lignes et prévisualisation décimale exacte `HT / Remise / TVA / TTC`.
  - Préférences de thème **3 modes** (`Clair` / `Sombre` / `Système` via registre `AppsUseLightTheme`) persistées dans `%LOCALAPPDATA%\CompanyGuard\ui_prefs.json`.

## 3. Séparation client / serveur & sécurité

- Aucune logique de serveur, Docker, PostgreSQL ou Supabase embarquée dans les clients.
- Section manuelle **Connexion serveur privé** intacte sur Android et Windows.
- Sauvegardes portables chiffrées `COMPANY_GUARD_ENC_V3`, appairage QR 5 minutes et journalisation d'audit intégralement préservés.

## 4. Résultats de vérification réelle (conteneur Linux)

- **Tests unitaires & Robolectric Android** (`./gradlew :app:testDebugUnitTest --rerun-tasks`) :
  - **29 / 29 réussis** (0 échec, 0 ignoré) :
    - `CompanyGuardRobolectricTest` : 9/9
    - `DatabaseMigrationAndOfflineTest` : 2/2
    - `ExampleRobolectricTest` : 1/1
    - `ExampleUnitTest` : 1/1
    - `FormValidatorsAndMetaTest` : 5/5 (nouveaux)
    - `FormattersTest` : 4/4
    - `SecurityManagerTest` : 6/6
    - `ThemeAndViewPersistenceRobolectricTest` : 1/1 (nouveau)
- **Compilation Android Release & Lint Vital** (`./gradlew :app:assembleRelease`) :
  - **Réussi** (`BUILD SUCCESSFUL`), zéro warning sur `compileDebugKotlin`.
  - Signature **APK Signature Scheme v2** vérifiée (`apksigner verify --verbose` : `Verifies`, `Number of signers: 1`).
  - Artefact : `release/android/company-guard-release.apk` (`15M`).
  - SHA-256 : `3727a48e8ea7aed55d34a0f94b9f1ff6fe7c7d609ef6f34148820d87979fbcf6`.
  - Keystore éphémère supprimé automatiquement en fin de build (`trap`).
- **Validation syntaxique XAML Windows** (`python3 xml.etree.ElementTree`) :
  - **4 / 4 valides** (`App.xaml`, `MainWindow.xaml`, `BleuGardienDark.xaml`, `BleuGardienLight.xaml`).
- **Tests API serveur** (`node --test server/tests/api.test.mjs`) :
  - **5 / 5 réussis** (0 échec, 0 ignoré).

## 5. Éléments non exécutables dans ce conteneur (à valider hors ligne / sur poste cible)

- Compilation et exécution de l'application WPF Windows (`.NET 10` / `dotnet` absent sur cet environnement Linux) et génération de l'installateur Inno Setup.
- Test physique sur appareil Android réel et capture de captures d'écran en direct (`adb` et émulateur non disponibles).
- Signature Play Store définitive avec un keystore de production permanent conservé hors dépôt.
