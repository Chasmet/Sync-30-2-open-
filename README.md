# Sync 30 Open

Application Android de synchronisation labiale par IA générative locale. Le projet est en phase de sélection et validation du moteur; aucun APK fonctionnel n'est encore publié.

## Exigences
- Entrée: vidéo d'une personne consentante et audio importé (parole ou chant). Sortie: MP4 avec les mouvements labiaux générés à partir de l'audio, sans remplacer l'identité ni le décor.
- Android Java, minSdk 21 pour l'application, compileSdk/targetSdk 34; la disponibilité du moteur dépend du matériel.
- Aucun serveur, aucune API distante de génération, aucun envoi des médias. Une connexion est nécessaire uniquement pour les téléchargements de modèles et les mises à jour volontaires.
- L'inférence doit utiliser un vrai réseau neuronal entraîné. Aucun étirement géométrique, animation basée sur le volume ou simple remplacement audio ne constitue un résultat acceptable.
- Détection et suivi du visage, extraction des caractéristiques audio, inférence neuronale, fusion de la région générée et encodage local. Aperçu court avant rendu complet, annulation, progression réelle, gestion mémoire/température, comparaison avant/après.
- Interface française sombre, cyan/violet, onglets Accueil, Sync, Modèles, Paramètres. Export galerie et historique local.

## Évaluation des moteurs
- [NanoAvatar](https://github.com/wpydcr/NanoAvatar): Android natif démontré; vérifier l'import de vidéo arbitraire, l'export, les SoC compatibles, la qualité sur chant et le support du français. Poids CC BY-NC 4.0: usage non commercial uniquement sans licence supplémentaire.
- [MuseTalk](https://github.com/TMElyralab/MuseTalk): candidat qualité et usage commercial sous réserve des licences des dépendances et du portage mobile mesuré. Pas de garantie d'exécution Android à ce stade.
- [Wav2Lip](https://github.com/Rudrabha/Wav2Lip): candidat de référence non commercial, pas de distribution comme moteur commercial.
- [LatentSync](https://github.com/bytedance/LatentSync): référence qualité, contraintes de ressources élevées.
- Aucun poids de modèle n'est redistribué sans vérification de sa licence et de sa provenance.

## Modules et mises à jour (SkillMajAuto)
Stocker les modèles dans un dossier persistant privé, indépendant de l'APK. Chaque module possède identifiant, version, compatibilité, taille, URL HTTPS, SHA-256 et licence. Vérifier les téléchargements avant activation; conserver l'ancien module fonctionnel jusqu'à validation du nouveau. Ne jamais télécharger un module inchangé. Mise à jour des modèles sur consentement, option Wi-Fi, et possibilité de garder une version stable.
Pour l'APK: GitHub Actions, Gradle, signature stable détenue exclusivement par la CI, versionCode croissant, Release stable avec APK et SHA-256. Dans Paramètres, vérifier releases/latest, afficher versions et notes, télécharger avec progression, vérifier package, signature et version, puis ouvrir l'installateur Android. Aucune clé privée ou jeton dans l'APK. Préserver projets et modèles.

## Conditions avant publication
- Inférence neuronale réelle et export MP4 testés sur Android en mode avion avec vidéo et audio distincts.
- Contrôler le rendu sur parole et rap en français, en particulier consonnes, dents, visages en mouvement, absence de scintillement et conservation du décor; relever durée, mémoire, température et qualité.
- Vérifier qu'un moteur absent ou incompatible produit une erreur explicite, jamais un faux succès.
- Vérifier la licence des poids et dépendances pour l'usage prévu.
- Compilation Gradle réussie, APK signé, Release accessible, mise à jour d'une version précédente testée avec conservation des fichiers. Ne publier aucune version annoncée fonctionnelle avant vérification.
