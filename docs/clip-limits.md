# Limites de génération

Exigence utilisateur validée : choix de durée de sortie de 5, 10 ou 15 secondes par génération, maximum 15 secondes.

- Afficher dans l'écran de synchronisation, avant le lancement, trois boutons exclusifs : 5 s, 10 s, 15 s. Afficher la durée sélectionnée. Par défaut : 5 s (pour limiter la charge initiale).
- Autoriser l'import de médias plus longs, avec sélection indépendante du début vidéo et audio et prévisualisation des extraits.
- Désactiver les durées qui dépassent les médias disponibles après les points de départ; expliquer le motif. Ne pas tronquer silencieusement ni boucler la vidéo.
- Vérifier les horodatages à l'export; aucune sortie ne doit dépasser la durée choisie. À 25 FPS : 125, 250 ou 375 images; à 30 FPS : 150, 300 ou 450 images.
- Aperçu neuronal de 3 secondes maximum. Conserver la résolution source jusqu'à 1080p comme cible, sans prétendre que le moteur génère un visage natif 1080p.
- NanoAvatar et MuseTalk 1.5 : conserver les contraintes de licence et de compatibilité indiquées dans mobile-optimization.md. Aucun filigrane ajouté par l'application; respecter les obligations de licence.
- Traiter les images par petits lots, gérer la température et la mémoire; ne pas présumer que la limite de 15 secondes rend un moteur compatible.
- Tester chacune des trois durées, les médias trop courts et supérieurs à 15 secondes, les décalages audio/vidéo, les annulations et l'export en mode avion, avec chaque moteur.

Statut : spécification uniquement; interface, performances, résolution de sortie et compatibilité des moteurs restent à valider sur Android.
