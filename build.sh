#!/data/data/com.termux/files/usr/bin/bash
# Spustí debug build na GitHubu, počká, stáhne APK a nainstaluje ho přes adb do TV.
set -euo pipefail

last_run() { gh run list -w debug.yml -L1 --json databaseId -q '.[0].databaseId // 0'; }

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
    local tv old id out
    tv=$(cat .tv-ip)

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

    out=$(mktemp -d)
    gh run download "$id" -n debug-apk -D "$out"
    adb connect "$tv"
    if ! adb -s "$tv" install -r "$out/app-debug.apk"; then
        rm -rf "$out"
        echo "Instalace selhala. Při UPDATE_INCOMPATIBLE (jiný podpis) nejdřív:"
        echo "adb -s $tv uninstall com.saros.mytv.tv"
        exit 1
    fi
    rm -rf "$out"
    echo "Nainstalováno na $tv."
}
main "$@"; exit
