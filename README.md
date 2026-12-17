# BF990 — app Android pour la balance Beurer BF 990

App Android qui lit la balance Beurer BF 990 directement en Bluetooth, sans compte Beurer, sans cloud et sans Wi-Fi. Elle crée un profil sur la balance, récupère poids, IMC, masse grasse, eau et muscles, et garde l'historique sur le téléphone.

Basée sur [BF990 scale app](https://github.com/ewanold/beurer-bf990) d'Ewald Arnold (licence MIT, voir `LICENSE`), avec ces ajouts :

- création du profil sur la balance depuis l'app (date de naissance, sexe, taille) ;
- code personnel aléatoire propre à chaque installation, au lieu d'un code fixe ;
- mise à l'heure de l'horloge de la balance à chaque synchronisation ;
- récupération des pesées faites sans ouvrir l'app ;
- lecture du firmware et journal technique partageable ;
- interface en français ;
- compilation automatique par GitHub Actions.

## Installer

1. Ouvrir [la dernière version](../../releases/latest) depuis le téléphone et télécharger `BF990-….apk`.
2. Samsung : désactiver temporairement *Paramètres > Sécurité et confidentialité > Blocage automatique*, installer l'APK, puis le réactiver.
3. Ouvrir l'app, autoriser « Appareils à proximité », aller dans **Réglages > Mon profil sur la balance**.

Une nouvelle version s'installe par-dessus l'ancienne sans perdre les données.

## Compiler

Chaque push sur `main` lance `.github/workflows/build.yml`. Le secret `SIGNING_KEYSTORE_B64` (clé de signature en base64) doit exister pour que les versions se mettent à jour l'une par-dessus l'autre ; sans lui, le build sert seulement de test. L'APK et le journal de compilation sont aussi copiés sur la branche `build-output`.

## Protocole

Voir `docs/BF990-protocol.md` (observé sur le firmware V02.13).
