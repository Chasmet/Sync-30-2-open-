# Limites de génération

Exigence utilisateur validée : durée maximale de sortie 15 secondes par génération.

- Autoriser l'import de médias plus longs, avec sélection indépendante du début vidéo et audio et prévisualisation des extraits.
- Limiter la durée de rendu à 15 secondes et aux durées réellement disponibles après les points de départ. Ne pas tronquer silencieusement ni boucler la vidéo.
- Vérifier les horodatages à l'export; aucune sortie ne doit dépasser 15 secondes. À 25 FPS : au plus 375 images; à 30 FPS : au plus 450 images.
- Aperçu neuronal de 3 secondes maximum. Conserver la résolution source jusqu'à 1080p comme cible, sans prétendre que le moteur génère un visage natif 1080p.
- NanoAvatar et MuseTalk 1.5 : conserver les contraintes de licence et de compatibilité indiquées dans mobile-optimization.md. Aucun filigrane ajouté par l'application; respecter les obligations de licence.
- Traiter les images par petits lots, gérer la température et la mémoire; ne pas présumer que la limite de 15 secondes rend un moteur compatible.
- Tester les durées courtes et les entrées supérieures à 15 secondes, les décalages audio/vidéo, les annulations et l'export en mode avion.

Statut : spécification uniquement; performances, résolution de sortie et compatibilité des moteurs restent à valider sur Android.
