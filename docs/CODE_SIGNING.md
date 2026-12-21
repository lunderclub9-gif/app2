# Production Code Signing and Distribution Security

## Android

### Permanent release keystore
- A permanent release keystore must be created **once** and reused for every future release.
- Create it locally (do not commit it):
  `keytool -genkeypair -v -keystore release.keystore -alias upload -keyalg RSA -keysize 2048 -validity 10000`
- Encode it to base64 and save it as the GitHub Actions secret `ANDROID_RELEASE_KEYSTORE_BASE64`.
- Save the passwords and alias as secrets `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_PASSWORD`, `ANDROID_KEY_ALIAS` (optional, defaults to `upload`).

### CI behavior
- The release workflow (`.github/workflows/automatic-release.yml`) decodes the keystore from the secret.
- If `ANDROID_RELEASE_KEYSTORE_BASE64` is missing, the build **fails** instead of falling back to a temporary debug key.
- The APK is built with `assembleRelease` and signed with the permanent key.
- Signature verification uses `apksigner verify --verbose`.
- SHA-256 checksums are generated for every artifact.

### Verify manually
```
apksigner verify --verbose company-guard-android.apk
sha256sum company-guard-android.apk
```

### Important
- Never commit the keystore or passwords.
- Never generate a new key for an update; Android requires the same signing identity for updates.
- A signed APK is not proof that the app is malware-free.

## Windows (Authenticode)

### Certificate options
- A self-signed certificate does **not** remove SmartScreen warnings. SmartScreen uses reputation, and self-signed binaries have no reputation.
- A trusted code-signing certificate (OV or EV) from a certificate authority removes the "Unknown publisher" warning. An EV certificate may reduce SmartScreen warnings faster.
- Paid Windows certificates are optional. Without one, the installer is published unsigned and users see SmartScreen warnings.

### CI behavior
- If `WINDOWS_CERT_BASE64` and `WINDOWS_CERT_PASSWORD` secrets are set, the installer is signed with Authenticode (`signtool sign /fd sha256 ... /tr http://timestamp.digicert.com /td sha256`).
- If the secrets are missing, the installer is published unsigned and a warning is logged.
- Signature verification uses `signtool verify /pa`.
- SHA-256 checksums are generated for every artifact.

### Owner steps for a paid certificate
1. Purchase an OV or EV code-signing certificate from a trusted CA.
2. Export it as a PFX file.
3. Encode the PFX to base64 and store it as `WINDOWS_CERT_BASE64`.
4. Store the PFX password as `WINDOWS_CERT_PASSWORD`.
5. Re-run the release workflow; the installer will be signed and timestamped.

### Verify manually
```
signtool verify /pa CompanyGuard-Setup-1.0.0.exe
Get-FileHash CompanyGuard-Setup-1.0.0.exe -Algorithm SHA256
```

### SmartScreen note
- Signing proves publisher identity and file integrity.
- SmartScreen reputation builds over time and downloads; a new signed binary may still show a warning until reputation is established.
- A self-signed certificate does not establish trust with SmartScreen.