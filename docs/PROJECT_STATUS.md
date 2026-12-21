# COMPANY GUARD — Rapport d'audit & État réel

## Données de production / mode local
- La création d'un espace démarre avec des tables métier vides : aucun employé, véhicule, équipement, contrat, document, rendez-vous, stock ou facture fictifs n'est injecté.
- Le chargement des données de démonstration a été retiré de l'écran d'inscription, du ViewModel et du repository.
- Les données créées par les tests restent confinées aux bases en mémoire / fixtures de test et ne sont pas chargées dans l'application installée.
- Le mode actuel est un espace local sur l'appareil Android. La synchronisation multi-appareils n'est pas active tant que le serveur central n'est pas installé et que le client de synchronisation réel n'est pas implémenté.

## Matrice de vérification Android
| Domaine | Implémenté | Test unitaire | Test Robolectric | Appareil physique | Bloqué / Non testé |
|---|---|---|---|---|---|
| Auth locale PBKDF2 + session Keystore | Oui | — | Oui | Non testé | — |
| Employés / Flotte / Équipements / Contrats | Oui | — | Partiel (Room) | Non testé | — |
| Documents (SAF + octets magiques + SHA-256) | Oui | — | Oui (validation) | Non testé | Aperçu PDF natif système |
| Tâches & Agenda (détection conflits) | Oui | — | Non | Non testé | — |
| Stock atomique & mouvements | Oui | — | Oui | Non testé | — |
| Facturation DZD HT/TVA/TTC (BigDecimal) + PDF | Oui | Oui (calcul) | Non (PDF) | Non testé | Impression physique |
| Corbeille réversible & restauration | Oui | — | Oui | Non testé | — |
| Sauvegarde complète + prévisu + restauration | Oui | — | Oui | Non testé | — |
| Jeton QR unique 5 min (expiration/usage unique) | Oui | — | Oui | Non testé | Scan caméra QR Windows↔Android |
| Droits par rôle (`RolePermissions`) | Oui | — | Oui | Non testé | — |
| Diagnostic HTTPS `/auth/v1/health` | Oui | — | Oui (URL guard) | Non testé | Serveur réel non déployé |
| Synchronisation distante Supabase | Contrats prêts | — | — | Bloqué | Serveur non installé |

## Blocages environnementaux vérifiés (conteneur Linux Android)
- **.NET SDK (`dotnet`), Wine, NSIS, Inno Setup** ne sont **pas installés** dans ce conteneur Linux gVisor (`x86_64`).
- L'application **Windows 11 (.NET LTS / WPF / MVVM / SQLite)** et son **installateur `.exe`/`.msi`** ne peuvent donc **pas être compilés ni testés** dans cet environnement.
- **Clé de signature Release** (`my-upload-key.jks` / variables `KEYSTORE_PATH`, `STORE_PASSWORD`, `KEY_PASSWORD`) absente : impossible de signer un APK Release de production sans exposer ni modifier la configuration de signature.
- **Dépôt Git** (`.git`) absent dans le répertoire de travail.
