# Epistola 2.0 pour Android

Client mail pour téléphone et tablette. Son cœur, écrit en Rust en partant de zéro, est celui de la [version Linux](https://github.com/MrP1xel/Epistola-2-Linux). L'interface est en Kotlin, avec Jetpack Compose.

<img src="docs/aide/tablette.webp" alt="Epistola sur une tablette" width="640"> <img src="docs/aide/liste.webp" alt="Epistola sur un téléphone" width="200">

Les captures montrent des messages inventés.

Le [guide illustré](docs/aide.md) décrit chaque fonction. Les nouveautés sont dans le [changelog](CHANGELOG.md).

## Installer

Il faut Android 8 ou plus récent.

1. Télécharge le fichier `.apk` de la [dernière version](https://github.com/MrP1xel/Epistola-2-Android/releases) sur l'appareil.
2. Ouvre-le. Android demande une fois d'autoriser l'installation depuis ton navigateur ou ton gestionnaire de fichiers.

Une nouvelle version s'installe par-dessus l'ancienne, sans perdre les comptes.

Pour Gmail, touche « Se connecter avec Google », ou utilise un [mot de passe d'application](https://myaccount.google.com/apppasswords).

## Compiler

Il faut Rust, un JDK 21, le SDK Android 36, le NDK 28.2.13676358 et `cargo-ndk`.

```sh
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
cargo install cargo-ndk --locked
./gradlew assembleDebug
```

L'APK est dans `app/build/outputs/apk/debug`. `-Pepistola.abis=arm64-v8a` ne compile que pour les téléphones récents, ce qui va plus vite.

Pour l'ouvrir avec de faux messages :

```sh
adb shell am start -n io.github.mrp1xel.epistola2.debug/io.github.mrp1xel.epistola2.MainActivity --ez demo true
```

Tests :

```sh
cargo test --manifest-path rust/Cargo.toml
./gradlew testDebugUnitTest
```

## Déclarer l'application chez Google

« Se connecter avec Google » ne marche que si l'application est déclarée dans un projet de la [console Google Cloud](https://console.cloud.google.com/auth/overview). Rien n'est à recopier dans le code.

1. Audience « Externe », puis **Publier l'application**. En mode test, Google retire l'accès au bout de sept jours.
2. Accès aux données : le champ d'application `https://mail.google.com/`.
3. Un client OAuth de type **Android** :
   - nom du package : `io.github.mrp1xel.epistola2`
   - empreinte SHA-1 : `F8:34:F7:BF:34:FD:5D:5A:00:DC:EC:61:8D:AD:B9:45:38:4F:47:E3`

Sans validation par Google, l'application affiche un avertissement et accepte 100 utilisateurs au plus. Une version compilée avec une autre clé, comme celle de débogage (`io.github.mrp1xel.epistola2.debug`), demande son propre client Android.

## Publier

Chaque changement de code sur `main` lance les tests, construit l'APK, le signe et publie une release. Le numéro vient de `rust/Cargo.toml`. S'il est déjà publié, un chiffre s'ajoute.

La signature vient de deux secrets du dépôt (Settings > Secrets and variables > Actions) :

- `ANDROID_KEYSTORE_BASE64` : le fichier de clé, encodé en base64. La clé s'appelle `epistola`.
- `ANDROID_KEYSTORE_PASSWORD` : son mot de passe.

Sans eux, l'APK est construit mais rien n'est publié. Garde une copie de cette clé : Android n'accepte une mise à jour que si elle est signée avec la même.

## Organisation

- `rust/` : le pont entre le cœur partagé et l'interface, par UniFFI
- `app/` : l'interface, les notifications et la relève en arrière-plan
- `docs/` : l'aide, affichée aussi dans l'application

## Licence

GPL-3.0 ou ultérieure. Une partie des icônes vient de Material Design Icons (Apache 2.0).
