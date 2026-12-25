#!/data/data/com.termux/files/usr/bin/bash
# Vezme nejnovější tv-fix*.zip (ze složky projektu nebo z Download), rozbalí, commitne a pushne.
set -euo pipefail

# vše ve funkci: zip může přepsat i tento skript
main() {
    cd "$(dirname "$(realpath "$0")")"
    local zip
    zip=$(ls -t tv-fix*.zip ../tv-fix*.zip 2>/dev/null | head -n1 || true)
    [ -n "$zip" ] || { echo "Nenašel jsem žádný tv-fix*.zip"; exit 1; }

    echo "Rozbaluji: $(basename "$zip")"
    unzip -oq "$zip" || [ $? -eq 1 ]          # 1 = jen varování

    git add -u                                # změněné a smazané soubory
    unzip -Z1 "$zip" | grep -v '/$' | git add --pathspec-from-file=-
    if git diff --cached --quiet; then
        echo "Žádná změna oproti poslednímu commitu."
    else
        git commit -qm "$(basename "$zip" .zip)"
        git --no-pager show --stat --format="Commit: %s" HEAD
    fi
    git push -q origin main
    echo "Pushnuto."
}
main "$@"; exit
