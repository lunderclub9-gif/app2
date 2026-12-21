# REVÊTEMENT — Guide d’installation Windows et Android

Ce guide couvre l’installation des deux clients REVÊTEMENT, leur fonctionnement hors ligne et leur connexion au même projet **Supabase Cloud**. Aucun serveur local, Docker, PostgreSQL local ou VPN LAN n’est requis pour l’utilisation normale.

> Les identifiants internes `CompanyGuard` restent inchangés pour préserver la compatibilité des données existantes. La marque visible est REVÊTEMENT.

## 1. Installation Windows

### Prérequis

- Windows 10 récent ou Windows 11 64 bits.
- Aucun serveur local ni installation Docker requise.
- Environ 200 Mo d’espace libre, plus l’espace réservé aux documents et sauvegardes locales.

### Étapes

1. Installez l’installateur Windows généré par le workflow de build.
2. Ouvrez REVÊTEMENT.
3. Créez ou utilisez votre compte Supabase Auth avec l’adresse e-mail autorisée.
4. L’application initialise un cache SQLite local vierge et associe l’espace de travail cloud autorisé.

## 2. Installation Android

### Prérequis

- Téléphone ou tablette Android compatible avec le `minSdk` du projet.
- Connexion Internet uniquement pour l’inscription, la connexion et la première synchronisation; le travail quotidien peut ensuite continuer hors ligne.

### Étapes

1. Installez l’APK signé fourni par le propriétaire du projet.
2. Ouvrez REVÊTEMENT.
3. Créez ou utilisez votre compte Supabase Auth.
4. L’application initialise Room/SQLite comme cache local et récupère uniquement les données autorisées par les politiques RLS.

## 3. Connexion cloud et sécurité

Les deux applications utilisent automatiquement les mêmes éléments :

- projet Supabase Cloud;
- Supabase Auth pour les sessions;
- PostgreSQL pour les données autoritatives;
- RPC et RLS pour les règles métier et l’isolation entre entreprises;
- bucket Storage privé `company-documents` pour les pièces jointes.

Les clients n’embarquent aucune clé `service_role`, aucun mot de passe PostgreSQL ni jeton administrateur. Les jetons de session sont stockés dans le coffre Windows ou Android prévu par la plateforme.

## 4. Fonctionnement hors ligne

Sans réseau, les utilisateurs peuvent créer et modifier les modules pris en charge. Les changements sont écrits localement et placés dans `sync_outbox`. Après reconnexion, la synchronisation envoie les opérations avec idempotence, récupère les changements distants et conserve les conflits au lieu d’écraser silencieusement une modification locale.

La base locale est un cache et une file de synchronisation, jamais une seconde source métier indépendante. Une sauvegarde portable chiffrée peut être créée avant une mise à jour ou un changement d’appareil.

## 5. Vérification entre les appareils

Pour une première vérification :

1. Connectez Windows et Android avec des utilisateurs autorisés de la même entreprise.
2. Créez un client ou une tâche sur Windows et lancez **Synchroniser maintenant**.
3. Vérifiez l’apparition sur Android.
4. Modifiez le même enregistrement sur Android et synchronisez.
5. Vérifiez le changement sur Windows.
6. Répétez avec une connexion Wi-Fi et une connexion mobile distinctes.
7. Déconnectez temporairement chaque appareil, créez une modification, redémarrez hors ligne, puis reconnectez-le.
8. Vérifiez que les changements sont récupérés sans doublon ni perte et que les conflits sont signalés.

## 6. Documents et factures

- Les documents sont envoyés vers le bucket Storage privé après contrôle du type, de la taille et de l’appartenance à l’entreprise.
- Les URLs publiques ne doivent pas être utilisées pour des documents privés.
- Les factures doivent conserver les montants HT, TVA et TTC après édition, redémarrage et synchronisation.
- Le taux de TVA provient de la configuration de l’application; il ne doit pas être supposé universel.

## 7. API Node.js historique

Le dossier `server/` reste disponible pour les tests et la compatibilité de déploiements historiques. Il n’est pas requis pour le MVP Supabase Cloud et ne doit pas être installé pour faire fonctionner normalement Windows et Android. Ne configurez cette API que si votre organisation maintient explicitement une intégration historique documentée.

## 8. Dépannage

| Symptôme | Vérification |
|---|---|
| Session expirée | Reconnectez-vous; le renouvellement de session doit être automatique lorsque le refresh token reste valide. |
| Données absentes | Vérifiez l’entreprise sélectionnée, le compte utilisé et les droits RLS. Lancez une synchronisation manuelle. |
| Synchronisation bloquée | Consultez l’état de la file locale, la dernière erreur et l’état du projet Supabase; ne supprimez pas la file à l’aveugle. |
| Document refusé | Vérifiez le type, la taille, le chemin de l’entreprise et les politiques Storage. |
| Conflit | Conservez les deux versions indiquées et choisissez explicitement la version à retenir; ne forcez pas une écriture SQL côté client. |

Pour les essais complets, utilisez le [rapport de phase](REVETEMENT_PHASE_REPORT.md) et le [guide de test propriétaire](PHASE_FIVE_TEST_GUIDE.md).
