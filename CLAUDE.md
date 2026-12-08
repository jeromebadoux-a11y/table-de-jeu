# Table de jeu – notes pour reprendre le travail

Projet personnel de Jérôme (MJ, malvoyant, francophone : répondre en français, textes grands et lisibles,
pas de rappels de règles inutiles). Deux tablettes Samsung Android.

## Ce que fait le projet

1. **Table de jeu** (tablette du MJ) : application web (PWA) affichée dans une coque Android WebView.
   - Colonne gauche étroite : scénarios ; liste ordonnée de sons/musiques ; toucher = jouer (fondu), retoucher = arrêter ;
     pause, arrêt en fondu, barre de position, volume progressif (Web Audio, GainNode) ; mode « Modifier » (▲ ▼ ∞ Aa ✕).
   - Droite : lecteur PDF (pdf.js 6 embarqué) : onglets par scénario, défilement, zoom pincement, page, recherche
     (surlignage approximatif), reprise à la dernière page.
   - Bouton « Diaporama » : panneau d'images du scénario ; toucher/glisser/flèches ‹ › pour afficher chez les joueurs ;
     aperçu « À l'écran des joueurs » avec « … en cours d'envoi » / « ✓ affichée chez les joueurs » ;
     ligne « Les joueurs revoient : … » ; écran noir ; diagnostic de connexion (Bluetooth / Wi-Fi / localisation / autorisations).
   - Tout est stocké dans IndexedDB de la tablette (fichiers copiés) ; rien n'est envoyé en ligne.
2. **Diaporama** (tablette des joueurs) : application Android native plein écran (EcranActivity) qui reçoit
   les images par Nearby Connections (Bluetooth puis Wi-Fi direct, sans internet).
   Les joueurs peuvent glisser parmi les images déjà montrées par le MJ ; un ordre du MJ reprend la priorité.

## Dépôt et publication

- Dépôt : https://github.com/jeromebadoux-a11y/table-de-jeu (public).
- **Interface web** (racine : index.html, sw.js, manifest, pdfjs/, fonts/) publiée par GitHub Pages
  (.github/workflows/pages.yml, avec un 2ᵉ essai automatique) : https://jeromebadoux-a11y.github.io/table-de-jeu/
  - Après toute modification de fichiers web : lancer `python3 tools/maj_sw.py` (version du cache = empreinte des fichiers).
    Le workflow le relance aussi.
  - Mise à jour automatique sur la tablette : service worker (skipWaiting + rechargement), vérification à l'ouverture,
    au retour, toutes les 10 min, au toucher de la ligne de version ; fenêtre « Mise à jour installée » avec la constante
    `NOTES` dans index.html (garder 3-4 lignes récentes seulement).
- **Applications Android** : dossier android/ (Java, sans AndroidX sauf dépendance play-services-nearby).
  - Deux variantes (productFlavors) : `controle` (ch.badoux.tabledejeu, « Table de jeu », MainActivity + WebView)
    et `diaporama` (ch.badoux.tabledejeu.diaporama, « Diaporama », EcranActivity).
  - Construites par .github/workflows/android.yml à chaque push touchant android/ ; release `android-N`
    avec `table-de-jeu.apk` et `diaporama.apk` ; versionCode = N, versionName 1.0.N.
  - En cas d'échec de construction, le journal est poussé sur la branche `build-logs` (build-android.log).
  - Signature : android/app/tabledejeu.jks, réglée dans android/app/build.gradle (signingConfigs). Garder la même clé,
    sinon les mises à jour ne s'installent plus par-dessus.
  - Mise à jour intégrée (Updater.java) : lit la dernière release GitHub, propose « Installer » (PackageInstaller),
    sinon bouton « Télécharger » par le navigateur. Sur Samsung, le **Bloqueur automatique** doit être désactivé.
  - Pas de SDK Android dans l'environnement de Claude : on ne peut pas compiler localement, seulement via GitHub Actions.

## Fichiers clés

- index.html : toute l'interface (CSS + JS en un fichier). Pont natif : `window.DiapoNative`
  (state, diag, connect, disconnect, has, acked, send(id, base64, show), show, black) ;
  événements natifs → `window.diapoEvent(json)` (state, error, need, shown, peek).
- Choix des fichiers : explorateur intégré en grands caractères (`choisir(kind)` dans index.html, panneau #fx) via le pont
  `window.FichiersNative` (Fichiers.java : acces, demander, racineChemin, existe, lister, lire(chemin, début, longueur) en base64,
  miniatures(listeJson, px) → window.fichiersMini(chemin, base64) en arrière-plan, rotation EXIF ; grille de vignettes pour les images).
  Autorisation « Accès à tous les fichiers » (MANAGE_EXTERNAL_STORAGE, variante controle) ; retour automatique à l'appli après l'accord.
  Le bouton Retour d'Android ferme d'abord l'explorateur (`window.retourNatif`). Sans pont (navigateur ou ancien APK) : <input type=file>.
- android/app/src/main/java/ch/badoux/tabledejeu/ : MainActivity (WebView, sélecteur de fichiers sans filtre de type,
  barre de navigation visible), Diapo (pilotage Nearby côté MJ), EcranActivity (écran des joueurs), Perms (autorisations
  et diagnostic), Updater.
- Protocole Nearby : image envoyée en STREAM [writeUTF(id) + JPEG] ; BYTES JSON {"t":"show"|"black"} ;
  retours {"t":"got"|"need"|"shown"|"peek"}. Préchargement une image à la fois, annulé (cancelPayload) dès qu'une image
  est demandée ; relance de l'ordre si pas de « shown » après 3,5 s (4 essais).

## Historique des problèmes réglés

- PDF « grisés » dans le sélecteur Android : ne jamais filtrer par type MIME (type « Fichier »), vérifier le contenu en JS.
- Fenêtres trop hautes : boîte limitée à 90 vh, texte défilant.
- Images perdues : l'identifiant voyageait séparément du fichier → maintenant dans le même flux.
- Ordres bloqués derrière le préchargement → préchargement séquentiel + annulation.
- Fausse confirmation « affichée » → confirmation remise à zéro à chaque demande.
- Diaporama avec beaucoup d’images : grille écrasée, barres ▲ ▼ ✕ cachées → grid-auto-rows:max-content + min-height:0 (même précaution flex:none pour la liste des sons).
- Sélecteur Android : impossible d'en sortir (pas de bouton Retour) et limité à Download/Documents → explorateur intégré.

## Pistes en attente

- Mémoriser l'historique des images montrées côté Diaporama entre deux lancements (proposé, pas encore demandé).
- Vérifier la qualité de liaison affichée (« liaison lente (Bluetooth seul) » vs « rapide ») si la lenteur persiste.
