#!/usr/bin/env bash
# Diagnóstico do KGF Remote — rode no Termux do celular do desktop.
# Uso: bash diagnostico.sh
set -u

ok()   { printf '  [ OK ]   %s\n' "$1"; }
bad()  { printf '  [FALHA] %s\n' "$1"; }
info() { printf '           %s\n' "$1"; }

cd "$(dirname "$0")" || exit 1

echo
echo "KGF Remote — diagnóstico"
echo "------------------------------------------------"

# 1) ambiente
if command -v pkg >/dev/null 2>&1; then
  ok "rodando no Termux"
else
  bad "não parece ser o Termux (está dentro do Linux/proot?)"
  info "rode este script no app Termux, fora da distro Linux"
fi

if command -v xdotool >/dev/null 2>&1; then
  ok "xdotool: $(command -v xdotool)"
else
  bad "xdotool não está instalado"
  info "rode: pkg install x11-repo xdotool python"
fi

if command -v python >/dev/null 2>&1; then
  ok "python: $(command -v python)"
else
  bad "python não está instalado"
  info "rode: pkg install python"
fi

if python - <<'PY' >/dev/null 2>&1
import ctypes
ctypes.CDLL("libX11.so.6")
try:
    ctypes.CDLL("libXtst.so.6")
except OSError:
    ctypes.CDLL("libXtst.so")
PY
then
  ok "bibliotecas XTEST (libX11/libXtst) disponíveis — injeção rápida"
  info "o receptor deve mostrar: Injeção: XTEST nativo (rápido)"
else
  bad "libX11/libXtst não encontradas (injeção ficará lenta, via xdotool)"
  info "rode: pkg install x11-repo xdotool"
fi

# 2) displays
echo
echo "Procurando o X11 do Termux:X11..."
CANDS=""
[ -n "${DISPLAY:-}" ] && CANDS="$DISPLAY"
for n in 0 1 2 3; do CANDS="$CANDS :$n"; done

FOUND=""
GEOM=""
for d in $CANDS; do
  g=$(DISPLAY="$d" xdotool getdisplaygeometry 2>/dev/null) || continue
  [ -n "$g" ] || continue
  ok "display $d responde ($g)"
  if [ -z "$FOUND" ]; then
    FOUND="$d"
    GEOM="$g"
  fi
done

if [ -z "$FOUND" ]; then
  bad "nenhum display respondeu"
  info "abra o app Termux:X11 (com o Linux dentro) e rode de novo"
  echo
  exit 1
fi

# 3) teste de movimento
echo
echo "Teste de injeção no display $FOUND:"
set -- $GEOM
W=${1:-640}
H=${2:-480}
CX=$((W / 2))
CY=$((H / 2))
if DISPLAY="$FOUND" xdotool mousemove "$CX" "$CY" 2>/dev/null; then
  ok "mouse movido para o centro (${CX}, ${CY})"
  info "olhe a tela: o ponteiro foi para o centro?"
else
  bad "não consegui mover o mouse"
fi

# 4) IPs
echo
echo "IPs deste celular (use um deles no app):"
if command -v ip >/dev/null 2>&1; then
  ip -4 addr show 2>/dev/null \
    | awk '/inet / && $2 !~ /^127\./ {sub(/\/.*/, "", $2); print "  " $2}'
else
  python - <<'PY' 2>/dev/null
import socket
ips = set()
try:
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    s.connect(("8.8.8.8", 80))
    ips.add(s.getsockname()[0])
    s.close()
except Exception:
    pass
for ip in sorted(ips):
    print("  " + ip)
PY
fi

echo
echo "------------------------------------------------"
echo "Se o ponteiro se mexeu, está tudo certo. Rode:"
echo "  bash start-receiver.sh --display $FOUND"
echo
echo "Se NÃO se mexeu:"
echo "  - confirme que o Termux:X11 está aberto e visível"
echo "  - se aparecer 'Authorization required', feche e abra o Termux:X11"
echo "  - se estiver dentro do Linux (proot), rode o receptor no Termux,"
echo "    não dentro da distro"
echo
