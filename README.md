# COMPANY GUARD

Écosystème de gestion d'entreprise hors ligne d'abord (Android + Windows 11 + synchronisation future Supabase auto-hébergée). Interface intégralement en français, thème **Bleu Gardien** (sombre par défaut + mode clair).

## Structure du dépôt
- `app/` — Application **Android** (Kotlin, Jetpack Compose, Material 3, Room v2, SQLite, Keystore, PBKDF2 210k, sauvegardes portables `COMPANY_GUARD_ENC_V3`).
- `windows/` — Application **Windows Desktop V1** (.NET 10 LTS, WPF, MVVM, SQLite WAL, services arrière-plan légers).
  - `windows/CompanyGuard.Desktop/` — Application WPF principale.
  - `windows/CompanyGuard.Tests/` — Tests unitaires xUnit.
  - `windows/installer/CompanyGuardSetup.iss` — Script d'installateur Inno Setup 6.
- `.github/workflows/build-windows.yml` — Workflow GitHub Actions (`windows-latest`) pour compiler, tester, publier et empaqueter l'installateur Windows.
- `docs/` — Contrats inter-plateformes, schéma PostgreSQL + RPC atomiques, politiques RLS/Storage/Realtime, format de sauvegarde `COMPANY_GUARD_ENC_V3`, guide serveur manuel et rapport d'état.
- `release/android/` — Emplacement de l'APK Android Release signé localement + checksum `.sha256` (binaires exclus de Git).
- `release/windows/` — Emplacement cible de l'installateur Windows produit par GitHub Actions + checksum `.sha256` (binaires exclus de Git).

## Compilation et tests Android
```bash
./gradlew :app:testDebugUnitTest --rerun-tasks
KEYSTORE_PATH=/chemin/vers/cle.jks STORE_PASSWORD=... KEY_PASSWORD=... ./gradlew :app:assembleRelease
```
Ne jamais committer de fichier `.jks`, `.keystore`, `.env` ni d'APK binaire.

## Compilation Windows 11 (via GitHub Actions ou poste Windows)
Sous Windows avec **.NET 10 LTS SDK** et **Inno Setup 6** :
```powershell
dotnet test windows/CompanyGuard.Tests/CompanyGuard.Tests.csproj -c Release
dotnet publish windows/CompanyGuard.Desktop/CompanyGuard.Desktop.csproj -c Release -r win-x64 --self-contained true -p:PublishReadyToRun=false -o publish/windows
& "C:\Program Files (x86)\Inno Setup 6\ISCC.exe" windows\installer\CompanyGuardSetup.iss
```
Sur GitHub, le workflow `.github/workflows/build-windows.yml` automatise ces étapes sur un runner `windows-latest`.

## Sécurité et sauvegardes
- Hachage des mots de passe : `PBKDF2-HMAC-SHA256` (**210 000 itérations**, sel aléatoire versionné `v2$210000$<sel>`, ré-hachage automatique depuis l'ancien format 100k).
- Sauvegardes portables `.cgbak` : `COMPANY_GUARD_ENC_V3` (`PBKDF2-HMAC-SHA256` 210k + sel 32 octets + `AES-256-GCM` + AAD), compatibles Android ↔ Windows (voir `docs/BACKUP_FORMAT.md`).
- Appairage QR : jetons aléatoires 24 octets, expiration 5 minutes, usage unique, révocables, condensat SHA-256 + RPC PostgreSQL atomique `public.claim_pairing_token`.
- Aucune clé administrative (`service_role`) ni secret privé n'est stocké dans les clients ou dans Git.
