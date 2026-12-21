# REVÊTEMENT — Guide de test réel propriétaire (phase 5)

Ce guide sert à valider l’application sur un PC Windows et un téléphone Android réels. Il complète les tests automatisés; il ne faut pas supprimer la base ou ignorer un échec pour obtenir un résultat positif.

## 1. Préparer les fichiers

Récupérez uniquement les artefacts d'un workflow réussi sur **main après fusion de PR #21** :

- installateur Windows `Revetement-Setup-1.0.0.exe`;
- APK Android **release** `revetement-android.apk`, signé par la clé permanente du propriétaire;
- fichier SHA-256 correspondant à chaque fichier;
- documentation correspondant au même commit.

N'installez pas les APK de validation d'un build PR : ils utilisent une clé éphémère et ne pourront pas être mis à jour par l'APK release signé par la clé permanente. Le workflow doit afficher une correspondance exacte de l'empreinte SHA-256 du certificat Android avant de distribuer l'APK officiel.

Notez le commit, la version de l'installateur et l'empreinte de l'APK. Ne partagez jamais de mot de passe, clé `service_role`, chaîne PostgreSQL ou jeton de session dans une capture.

## 2. Installer

### Windows

1. Sur Windows 10/11 64 bits, lancez `Revetement-Setup-1.0.0.exe`.
2. Le binaire interne s'appelle encore `CompanyGuard.exe`; ce nom technique est conservé pour compatibilité.
3. L'installateur n'est pas signé Authenticode à ce stade. Windows SmartScreen peut donc afficher un avertissement; vérifiez le SHA-256 avant de choisir de continuer.
4. Ouvrez REVÊTEMENT et vérifiez le logo, la langue française et le thème.

### Android

1. Vérifiez le SHA-256 de `revetement-android.apk`.
2. Vérifiez que la CI a confirmé le certificat permanent du propriétaire.
3. Installez l'APK release sur le téléphone de test.
4. Ouvrez REVÊTEMENT et vérifiez la langue française, le nom visible et les autorisations demandées.

## 3. Créer les comptes de test

Utilisez deux comptes de test distincts :

- compte A dans l’entreprise A;
- compte B dans l’entreprise B;
- si possible, un second utilisateur autorisé dans l’entreprise A.

N’utilisez pas les comptes ni les données de production. Vérifiez que chaque appareil affiche uniquement l’entreprise autorisée.

## 4. Tester les fonctions principales

Pour chaque module visible — clients, employés, véhicules, équipements, contrats, documents, rendez-vous, tâches, stock et factures — testez :

1. créer un enregistrement;
2. fermer et rouvrir l’application;
3. rechercher et filtrer;
4. modifier l’enregistrement;
5. le supprimer ou l’archiver;
6. le restaurer depuis la corbeille si cette action est proposée;
7. vérifier le message d’erreur avec une valeur invalide;
8. vérifier l’état vide lorsqu’aucun enregistrement n’existe.

Pour une facture, notez le montant HT, le taux de TVA, la remise et le TTC. Après édition, redémarrage et synchronisation, les valeurs doivent rester exactes avec l’arrondi prévu.

## 5. Tester la synchronisation normale

1. Connectez Windows sur le Wi-Fi domestique.
2. Connectez Android sur un autre Wi-Fi ou sur les données mobiles.
3. Créez un client sur Windows et déclenchez **Synchroniser maintenant**.
4. Vérifiez son apparition sur Android.
5. Modifiez-le sur Android et synchronisez.
6. Vérifiez le changement sur Windows.
7. Répétez avec une facture, une tâche et un document autorisé.
8. Vérifiez l’heure de dernière synchronisation et l’absence de doublons.

## 6. Tester le mode hors ligne

Sur Windows puis sur Android :

1. coupez Internet;
2. créez et modifiez plusieurs enregistrements;
3. vérifiez que l’application reste utilisable et affiche clairement le mode hors ligne;
4. redémarrez l’application toujours hors ligne;
5. vérifiez que les changements sont conservés;
6. rétablissez Internet;
7. déclenchez une synchronisation;
8. vérifiez que chaque changement apparaît sur l’autre appareil une seule fois.

## 7. Tester les conflits

1. Déconnectez les deux appareils d’Internet.
2. Modifiez le même enregistrement différemment sur Windows et Android.
3. Reconnectez un appareil et synchronisez.
4. Reconnectez l’autre et synchronisez.
5. Vérifiez qu’un conflit est signalé, qu’aucune version n’est silencieusement perdue et que l’écran permet de choisir une résolution.
6. Vérifiez ensuite que les deux appareils convergent vers la décision choisie.

## 8. Tester les droits et les documents

- Avec l’entreprise A, tentez de lire, modifier et supprimer un identifiant appartenant à l’entreprise B : chaque opération doit être refusée.
- Téléversez un PDF ou une image autorisée, vérifiez son téléchargement sur l’autre appareil, puis testez un fichier interdit ou trop volumineux.
- Vérifiez qu’un document privé n’est pas accessible par une URL publique ou par un compte d’une autre entreprise.
- Testez la déconnexion, le redémarrage, l’expiration de session et la reconnexion.
- Testez qu'un appareil en attente d'approbation ne peut ni envoyer ni recevoir de données; cette vérification doit attendre la correction et le déploiement des RPC de production.

## 9. Sauvegarde locale et restauration

1. Créez une sauvegarde locale chiffrée avec un mot de passe de test fort.
2. Vérifiez que l’archive est lisible après fermeture de l’application.
3. Testez volontairement un mot de passe incorrect et une archive copiée puis altérée : l’import doit être refusé.
4. Restaurez uniquement dans un environnement de test, jamais par-dessus une base de production sans sauvegarde vérifiée.

## 10. Preuves à collecter

Pour chaque test, notez :

- date et heure;
- version et commit;
- appareil et réseau;
- compte de test utilisé;
- étapes exactes;
- résultat attendu;
- résultat observé;
- capture d’écran sans données sensibles;
- message d’erreur complet, sans jeton ni secret;
- identifiant local de l’enregistrement si nécessaire, sans données personnelles.

## 11. Signaler un bug

Utilisez un titre court, par exemple : `SYNC — modification Android absente sur Windows après reconnexion`.

Ajoutez :

1. environnement et versions;
2. préconditions;
3. étapes de reproduction;
4. résultat attendu;
5. résultat réel;
6. fréquence;
7. captures ou logs nettoyés;
8. impact et possibilité de contournement.

Ne joignez jamais `.env`, clé Supabase, mot de passe, token Bearer, URL PostgreSQL ou export de données de production.
