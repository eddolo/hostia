#!/bin/bash
# Interactive encrypted Linux hub. Run from the extracted release with Bash.
set -euo pipefail
fail() { printf '%s\n' "$1" >&2; exit 1; }
[[ $EUID != 0 && -t 0 && -t 1 ]] || fail "Use a regular user's interactive terminal."
[[ $HOME =~ ^/home/[a-zA-Z0-9._-]+$ && $(realpath "$HOME") == "$HOME" ]] || fail "A standard /home account is required."
[[ -z ${XDG_DATA_HOME:-} || $XDG_DATA_HOME == "$HOME/.local/share" ]] || fail "Custom XDG_DATA_HOME is unsupported."
binary=$HOME/.local/lib/hostia/hostia-hub
data=$HOME/.local/share/hostia
profile=$(dirname "$(realpath "$0")")/hostia-isolation.conf
[[ -x $binary && $(realpath "$binary") == "$binary" ]] || fail "Install the matching Linux binary first."
[[ -f $data/hub.sqlite3 && $(realpath "$data/hub.sqlite3") == "$data/hub.sqlite3" ]] || fail "Expected an existing encrypted hub in the default folder."
[[ -r $profile ]] || fail "Keep hostia-isolation.conf beside this script."
# A marker outside both bind mounts must disappear in the isolated namespace.
marker=$(mktemp "$HOME/.hostia-check.XXXXXXXX")
trap 'rm -f -- "$marker"' EXIT
options=(-p UnsetEnvironment=HOSTIA_DATA_DIR -p UMask=0077 -p NoNewPrivileges=yes -p MemoryMax=512M -p CPUQuota=150% -p TasksMax=128
         -p "ExecStartPre=/usr/bin/test ! -e $marker" --setenv=TOKIO_WORKER_THREADS=2)
while IFS= read -r setting || [[ -n $setting ]]; do
    case $setting in
        ''|'#'*|'[Service]'|ExecStartPre=*) continue ;;
        Environment=*) options+=("--setenv=XDG_DATA_HOME=$HOME/.local/share") ;;
        *) options+=(-p "${setting//%h/$HOME}") ;;
    esac
done < "$profile"
systemd-run --user --unit=hostia-isolated --pty --wait --collect --service-type=exec \
    "${options[@]}" "$binary" --encrypted-only
