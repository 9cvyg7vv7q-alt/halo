# Halo TV

Lecteur IPTV pour Android TV / Google TV, présenté comme une appli de streaming : onglets en haut, grand titre du contenu sélectionné, rangées d'affiches par catégorie. Il se connecte à un abonnement avec des identifiants Xtream (serveur, identifiant, mot de passe).

L'appli ne contient aucune chaîne ni aucun identifiant : tout est saisi sur l'appareil et y reste.

## Ce que fait l'appli

- **Accueil** : reprise de lecture (films et séries, avec l'épisode suivant quand un épisode est terminé), Ma liste, chaînes récentes et favorites, derniers ajouts, mieux notés, titres à découvrir. Ces rangées sont gardées sur l'appareil pour que l'accueil s'ouvre tout de suite.
- **TV en direct, Films, Séries** : une rangée par catégorie, chargée quand elle arrive à l'écran.
- **Fiche film** : résumé, année, genre, note, reprise, et les autres films de la même catégorie.
- **Fiche série** : bouton « Reprendre S1 E3 », saisons, épisodes avec image, durée et résumé (fournis par le serveur), épisodes vus cochés.
- **Lecteur intégré** (Media3 / ExoPlayer) : commandes propres à l'appli, épisode suivant automatique, choix de la piste audio et des sous-titres, taille de l'image. Les formats de son que l'appareil ne sait pas décoder (Dolby AC-3 / E-AC-3, DTS, TrueHD) passent par un décodeur logiciel FFmpeg.
- **4K** : les contenus 4K sont masqués par défaut sur un appareil qui ne décode pas la 4K (réglable).
- **Ma liste** : favoris et reprises.
- **Recherche** dans les chaînes, films et séries.
- **Réglages** : état du compte, date d'expiration, format du flux en direct (TS ou HLS), contenus 4K, décodage du son, historique, déconnexion.

## Télécommande

| Écran | Touche | Action |
|---|---|---|
| Accueil | OK | Ouvrir |
| Accueil | Appui long sur OK | Ajouter à / retirer de Ma liste (ou retirer de la reprise) |
| Accueil | Retour | Revenir aux onglets, puis quitter (deux appuis) |
| TV en direct | Haut / Bas | Chaîne suivante / précédente |
| TV en direct | OK | Afficher la chaîne et le programme en cours |
| Film / épisode | OK | Pause / lecture, et affiche les commandes |
| Film / épisode | Gauche / Droite | Reculer / avancer (de plus en plus vite en maintenant) |
| Film / épisode | Haut / Bas | Afficher les commandes |
| Film / épisode | Retour | Masquer les commandes, puis quitter |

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
- **Un film reste muet** : Réglages, « Décodage du son : logiciel pour tout », ou choisir une autre piste avec le bouton Audio du lecteur.
- **Un film ne se lance pas** (souvent de la 4K sur un appareil Full HD) : bouton « Lecteur externe » de la fiche, avec VLC installé, ou masquer la 4K dans Réglages.

## Technique

- Java, minSdk 23, cible Android 14. Dépendances : RecyclerView, Media3 1.5.0, décodeur FFmpeg de Jellyfin pour Media3, Glide 4.16.0.
- Licence : le décodeur FFmpeg est sous GPL-3.0, donc l'appli qui l'embarque se distribue sous GPL-3.0 (le code source est ce dépôt).
- `keystore/halotv.jks` est une clé de signature à usage personnel, incluse pour que toutes les compilations soient signées de la même façon.
- Compilation locale possible avec Android Studio (ouvrir le dossier) ou `./gradlew assembleRelease` (JDK 17).
