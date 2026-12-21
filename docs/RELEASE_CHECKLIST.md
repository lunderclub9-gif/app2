# COMPANY GUARD V2 — Guide Installation & Checklists

## Installation Windows 11
1. Poussez la branche sur GitHub et lancez le workflow **Build Windows Desktop V1** (`.github/workflows/build-windows.yml`).
2. Téléchargez l'artéfact `company-guard-windows-installer` (`CompanyGuard-Setup-1.0.0.exe` + `.sha256`).
3. Vérifiez le condensat avec `Get-FileHash CompanyGuard-Setup-1.0.0.exe -Algorithm SHA256`.
4. Lancez l'installateur (conserve `%LocalAppData%\CompanyGuard\` lors des mises à jour).

## Installation Android
1. Artéfact vérifié localement : `release/android/company-guard-release.apk` (SHA-256 : `52c9a1e7448c31e7fbced4ac7fab2a6fe2894b3c39c7b057f9303932f2704ed6`).
2. Avant mise en production durable, signez avec votre keystore permanent via les secrets GitHub Actions (`ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`).

## Checklist avant mise en production
- [ ] Pousser `feature/company-guard-v2-production-complete` vers GitHub et ouvrir la PR vers `main`.
- [ ] Vérifier le succès complet du workflow `build-windows.yml` (compilation, xUnit, `CompanyGuard-Setup-1.0.0.exe`).
- [ ] Tester l'installation et la restauration `.cgbak` sur un téléphone Android réel et un PC Windows 11 réel.
- [ ] Déployer l'API (`server/`) ou Supabase (`supabase/`) en HTTPS / WireGuard avec secrets uniques.
- [ ] Effectuer un exercice complet de sauvegarde et restauration chiffrée.
