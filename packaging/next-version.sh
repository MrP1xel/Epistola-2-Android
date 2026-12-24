#!/bin/sh
# Choisit la version à publier et l'écrit dans rust/Cargo.toml et rust/Cargo.lock.
# Celle de rust/Cargo.toml sert si elle n'est pas encore publiée. Sinon un numéro s'ajoute :
# 2.0.0-alpha.14 donne 2.0.0-alpha.14.2, et 2.0.0 donne 2.0.1.
# Affiche la version ; le texte de la release va dans le fichier donné en argument.
set -eu
cd "$(dirname "$0")/.."
notes=$1
base=$(sed -n 's/^version = "\(.*\)"/\1/p' rust/Cargo.toml | head -1)
taken() { git rev-parse -q --verify "refs/tags/v$1" >/dev/null; }

version=$base
n=2
while taken "$version"; do
    case $base in
        *-*) version=$base.$n ;;
        *) version=${base%.*}.$((${base##*.} + n - 1)) ;;
    esac
    n=$((n + 1))
done
if [ "$version" != "$base" ]; then
    sed -i "s/^version = \"$base\"\$/version = \"$version\"/" rust/Cargo.toml
    # Seulement la crate du projet : le cœur partagé avec Linux a ses propres numéros.
    sed -i "/^name = \"epistola-mobile\"/{n;s/^version = \"$base\"\$/version = \"$version\"/;}" rust/Cargo.lock
fi

{
    if [ "$version" = "$base" ]; then
        awk -v v="$base" '/^## /{on = ($2 == v); next} on' CHANGELOG.md
    else
        previous=$(git describe --tags --abbrev=0 --match 'v*')
        git log --no-merges --format='- %s' "$previous..HEAD"
    fi
    cat <<END

## Installer

Pour Android 8 ou plus récent, téléphone et tablette. Télécharge \`epistola2_${version}.apk\` ci-dessous depuis l'appareil, ouvre-le, puis autorise l'installation quand Android le demande. Une version plus récente s'installe par-dessus et garde tes comptes.

[Guide illustré](https://github.com/MrP1xel/Epistola-2-Android/blob/main/docs/aide.md) · [Changelog](https://github.com/MrP1xel/Epistola-2-Android/blob/main/CHANGELOG.md)
END
} > "$notes"
echo "$version"
