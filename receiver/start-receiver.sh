#!/usr/bin/env bash
# Inicia o receptor do KGF Remote no Termux (celular do desktop).
cd "$(dirname "$0")" || exit 1
command -v termux-wake-lock >/dev/null 2>&1 && termux-wake-lock
exec python -u kgf_receiver.py "$@"
