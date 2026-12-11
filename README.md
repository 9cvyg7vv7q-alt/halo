# Halo TV

Lecteur IPTV pour Android TV / Google TV, présenté comme une appli de streaming : onglets en haut, grand titre du contenu sélectionné, rangées d'affiches par catégorie. Il se connecte à un abonnement avec des identifiants Xtream (serveur, identifiant, mot de passe).

L'appli ne contient aucune chaîne ni aucun identifiant : tout est saisi sur l'appareil et y reste.

## Ce que fait l'appli

- **TV en direct, Films, Séries** : une rangée par catégorie, chargée quand elle arrive à l'écran.
- **Fiche film / série** : résumé, année, genre, note, saisons et épisodes.
- **Lecteur intégré** (Media3 / ExoPlayer) : reprise de lecture, épisode suivant automatique, choix de la piste audio et des sous-titres.
- **Ma liste** : favoris et « Reprendre la lecture ».
- **Recherche** dans les chaînes, films et séries (le catalogue complet est téléchargé à la première recherche).
- **Réglages** : état du compte, date d'expiration, format du flux en direct (TS ou HLS), déconnexion.

## Télécommande

| Écran | Touche | Action |
|---|---|---|
| Accueil | OK | Ouvrir |
| Accueil | Appui long sur OK | Ajouter à / retirer de Ma liste (ou retirer de la reprise) |
| Accueil | Retour | Revenir aux onglets, puis quitter (deux appuis) |
| TV en direct | Haut / Bas | Chaîne suivante / précédente |
| TV en direct | OK | Afficher la chaîne et le programme en cours |
| Film / épisode | Gauche / Droite | Reculer de 10 s / avancer de 30 s |
| Film / épisode | OK | Afficher les commandes (pause, audio, sous-titres) |

## Obtenir l'APK (compilation automatique par GitHub)

1. Sur github.com, créer un dépôt **public** vide, par exemple `halo`.
2. Y déposer **tout le contenu de ce dossier** (y compris le dossier `.github`) : bouton « uploading an existing file », glisser les fichiers et dossiers, puis « Commit changes ».
3. Onglet **Actions** : la compilation démarre seule et dure environ 3 à 5 minutes. Coche verte = APK prêt.
4. L'APK est alors disponible à cette adresse fixe (remplacer `COMPTE` par le nom du compte GitHub) :

   `https://github.com/COMPTE/halo/releases/latest/download/halo.apk`

Chaque nouvelle modification poussée sur le dépôt recompile l'APK et met à jour cette adresse. Les versions successives s'installent l'une par-dessus l'autre sans perdre les réglages.

## Installer sur le projecteur

1. Ouvrir le navigateur du projecteur et saisir l'adresse ci-dessus.
2. Ouvrir le fichier téléchargé. Au premier essai, Android demande d'autoriser ce navigateur à installer des applications : accepter, puis relancer l'installation.
3. Lancer **Halo TV** et saisir le serveur (par exemple `http://exemple.com:8080`), l'identifiant et le mot de passe. On peut aussi coller le lien de playlist complet (`…/get.php?username=…&password=…`) dans le premier champ.

## En cas de souci

- **La compilation échoue (croix rouge dans Actions)** : ouvrir l'exécution, copier le message d'erreur en rouge.
- **Une chaîne ne démarre pas** : l'appli essaie seule l'autre format de flux ; on peut aussi le forcer dans Réglages.
- **Un film n'a pas de son ou ne se lance pas** (certains formats audio ne sont pas décodés par tous les appareils) : bouton « Lecteur externe » de la fiche, avec VLC installé.

## Technique

- Java, minSdk 23, cible Android 14. Dépendances : RecyclerView, Media3 1.4.1, Glide 4.16.0.
- `keystore/halotv.jks` est une clé de signature à usage personnel, incluse pour que toutes les compilations soient signées de la même façon.
- Compilation locale possible avec Android Studio (ouvrir le dossier) ou `./gradlew assembleRelease` (JDK 17).
