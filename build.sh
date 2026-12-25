#!/data/data/com.termux/files/usr/bin/bash
# Spustí debug build na GitHubu, počká, stáhne APK a nainstaluje ho přes adb do TV.
set -euo pipefail

last_run() { gh run list -w debug.yml -L1 --json databaseId -q '.[0].databaseId // 0'; }

connect() {
    timeout 15 adb connect "$1" 2>&1 | grep "connected to" && return
    echo "TV $1 neodpovídá. Zkontroluj, že je zapnutá a že sedí adresa v souboru .tv-ip."
    echo "Termux musí mít povolené oprávnění Zařízení v okolí."
    exit 1
}

main() {
    cd "$(dirname "$(realpath "$0")")"
    command -v adb >/dev/null || { echo "Chybí adb: pkg install android-tools"; exit 1; }

    # adresa TV: zeptá se jen poprvé, uložená v .tv-ip (není v gitu)
    if [ ! -s .tv-ip ]; then
        read -rp "IP adresa TV (port 5555 se doplní): " ip
        [ -n "$ip" ] || exit 1
        case "$ip" in *:*) ;; *) ip="$ip:5555" ;; esac
        echo "$ip" > .tv-ip
    fi
    local tv old id apk
    tv=$(cat .tv-ip)
    apk=~/mytvtv-apk
    adb start-server
    connect "$tv"                             # dřív než se čeká na build

    old=$(last_run)
    gh workflow run debug.yml --ref main
    id=$old
    for _ in $(seq 30); do
        sleep 2
        id=$(last_run)
        [ "$id" != "$old" ] && break
    done
    [ "$id" != "$old" ] || { echo "Build se nespustil, zkontroluj Actions na GitHubu."; exit 1; }

    echo "Build běží, čekám…"
    if ! gh run watch "$id" --exit-status --interval 10 >/dev/null; then
        gh run view "$id" --log-failed > build-error.txt || true
        echo "Build selhal. Výpis je v build-error.txt, chyby:"
        grep -E 'e: |error:|What went wrong|Could not' build-error.txt | cut -f3- | head -n 20 || true
        exit 1
    fi

    rm -rf "$apk"
    gh run download "$id" -n debug-apk -D "$apk"
    connect "$tv"
    if ! adb -s "$tv" install -r "$apk/app-debug.apk"; then
        echo "Instalace selhala, důvod je o řádek výš. APK zůstalo v telefonu, bez nového buildu:"
        echo "  adb -s $tv install -r $apk/app-debug.apk"
        echo "Při UPDATE_INCOMPATIBLE (jiný podpis) nejdřív:"
        echo "  adb -s $tv uninstall com.saros.mytv.tv"
        exit 1
    fi
    echo "Nainstalováno na $tv."
}
main "$@"; exit
