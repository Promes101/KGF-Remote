#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
KGF Remote — receptor de mouse/teclado para Termux:X11.

Roda no celular que tem o desktop (Termux:X11) e injeta os eventos
recebidos do APK KGF Remote usando xdotool.

Uso:
    pkg install x11-repo xdotool python
    python kgf_receiver.py

Opções:
    --port 8765          porta TCP
    --bind 0.0.0.0       interface
    --token 1234         senha (padrão: aleatória de 4 dígitos)
    --no-token           desliga a senha (NÃO recomendado)
    --display :0         display do X11 (padrão: usa $DISPLAY)
    --dry-run            só mostra os eventos, sem executar xdotool
    --verbose            mostra cada comando
"""

import argparse
import json
import os
import random
import re
import shutil
import socket
import subprocess
import sys
import threading
import time

KEY_RE = re.compile(r"^[A-Za-z0-9+_\-\[\];',./\\=` ]{1,40}$")
MODS = ("ctrl", "alt", "shift", "super")


def local_ips():
    ips = set()
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("8.8.8.8", 80))
        ips.add(s.getsockname()[0])
        s.close()
    except Exception:
        pass
    try:
        for info in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET):
            ip = info[4][0]
            if not ip.startswith("127."):
                ips.add(ip)
    except Exception:
        pass
    for cmd in (["ip", "-4", "addr"], ["ifconfig"]):
        try:
            out = subprocess.check_output(
                cmd, stderr=subprocess.DEVNULL, text=True, timeout=3
            )
        except Exception:
            continue
        for line in out.splitlines():
            m = re.search(r"inet\s+(?:addr:)?(\d+\.\d+\.\d+\.\d+)", line)
            if m and not m.group(1).startswith("127."):
                ips.add(m.group(1))
    return sorted(ips)


def detect_display():
    """Tenta descobrir o display do Termux:X11 quando $DISPLAY está vazio."""
    prefix = os.environ.get("PREFIX", "")
    tmpdir = os.environ.get("TMPDIR", "")
    bases = []
    if prefix:
        bases.append(os.path.join(prefix, "tmp", ".X11-unix"))
    if tmpdir:
        bases.append(os.path.join(tmpdir, ".X11-unix"))
    bases.append("/tmp/.X11-unix")
    for base in bases:
        for n in range(4):
            if os.path.exists(os.path.join(base, "X%d" % n)):
                return ":%d" % n
    return None


def probe_display(xdotool, env):
    """Confirma se o display responde de verdade (não só se o socket existe)."""
    try:
        r = subprocess.run(
            [xdotool, "getdisplaygeometry"],
            env=env,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            text=True,
            timeout=5,
        )
    except Exception as e:
        return None, str(e)
    if r.returncode == 0 and r.stdout.strip():
        return r.stdout.strip(), None
    err = (r.stderr or r.stdout or "código %d" % r.returncode).strip()
    return None, err


class X11Native:
    """Injeta eventos direto no X11 via XTEST (sem criar processo por evento).

    É o que deixa o mouse rápido: `xdotool` inicia um processo novo a cada
    comando, o que no Android leva dezenas de milissegundos.
    """

    MODS = {
        "ctrl": "Control_L",
        "alt": "Alt_L",
        "shift": "Shift_L",
        "super": "Super_L",
    }

    def __init__(self, display):
        import ctypes

        self.c = ctypes
        self.x11 = ctypes.CDLL("libX11.so.6")
        try:
            self.xtst = ctypes.CDLL("libXtst.so.6")
        except OSError:
            self.xtst = ctypes.CDLL("libXtst.so")

        self.x11.XInitThreads()
        self.x11.XOpenDisplay.argtypes = [ctypes.c_char_p]
        self.x11.XOpenDisplay.restype = ctypes.c_void_p
        self.x11.XFlush.argtypes = [ctypes.c_void_p]
        self.x11.XFlush.restype = ctypes.c_int
        self.x11.XStringToKeysym.argtypes = [ctypes.c_char_p]
        self.x11.XStringToKeysym.restype = ctypes.c_ulong
        self.x11.XKeysymToKeycode.argtypes = [ctypes.c_void_p, ctypes.c_ulong]
        self.x11.XKeysymToKeycode.restype = ctypes.c_ubyte

        self.xtst.XTestFakeRelativeMotionEvent.argtypes = [
            ctypes.c_void_p,
            ctypes.c_int,
            ctypes.c_int,
            ctypes.c_ulong,
        ]
        self.xtst.XTestFakeRelativeMotionEvent.restype = ctypes.c_int
        self.xtst.XTestFakeButtonEvent.argtypes = [
            ctypes.c_void_p,
            ctypes.c_uint,
            ctypes.c_int,
            ctypes.c_ulong,
        ]
        self.xtst.XTestFakeButtonEvent.restype = ctypes.c_int
        self.xtst.XTestFakeKeyEvent.argtypes = [
            ctypes.c_void_p,
            ctypes.c_uint,
            ctypes.c_int,
            ctypes.c_ulong,
        ]
        self.xtst.XTestFakeKeyEvent.restype = ctypes.c_int

        self.dpy = self.x11.XOpenDisplay(display.encode() if display else None)
        if not self.dpy:
            raise RuntimeError("não abriu o display %s" % display)
        self.cache = {}

    def relative(self, dx, dy):
        self.xtst.XTestFakeRelativeMotionEvent(self.dpy, int(dx), int(dy), 0)
        self.x11.XFlush(self.dpy)

    def button(self, b, press):
        self.xtst.XTestFakeButtonEvent(self.dpy, int(b), 1 if press else 0, 0)
        self.x11.XFlush(self.dpy)

    def click(self, b):
        self.button(b, True)
        self.button(b, False)

    def _keycode(self, name):
        name = self.MODS.get(name.lower(), name)
        if name not in self.cache:
            ks = self.x11.XStringToKeysym(name.encode())
            self.cache[name] = self.x11.XKeysymToKeycode(self.dpy, ks) if ks else 0
        return self.cache[name]

    def key(self, name, press):
        kc = self._keycode(name)
        if not kc:
            return False
        self.xtst.XTestFakeKeyEvent(self.dpy, kc, 1 if press else 0, 0)
        self.x11.XFlush(self.dpy)
        return True

    def combo(self, text):
        parts = [p.strip() for p in str(text).split("+") if p.strip()]
        if not parts:
            return False
        codes = []
        for p in parts:
            kc = self._keycode(p)
            if not kc:
                return False
            codes.append(kc)
        for kc in codes:
            self.xtst.XTestFakeKeyEvent(self.dpy, kc, 1, 0)
        for kc in reversed(codes):
            self.xtst.XTestFakeKeyEvent(self.dpy, kc, 0, 0)
        self.x11.XFlush(self.dpy)
        return True


class Injector:
    def __init__(self, dry=False, display=None, verbose=False):
        self.dry = dry
        self.verbose = verbose
        self.env = dict(os.environ)
        if display:
            self.env["DISPLAY"] = display
        self.xdotool = shutil.which("xdotool")
        if not self.dry and not self.xdotool:
            sys.exit(
                "xdotool não encontrado.\n"
                "Instale com: pkg install x11-repo xdotool"
            )
        self.x11_ok = False
        self.x11_msg = None
        if not self.dry:
            geom, err = probe_display(self.xdotool, self.env)
            if geom is None and not display:
                cands = []
                found = detect_display()
                if found:
                    cands.append(found)
                cands += [":%d" % n for n in range(4)]
                for d in cands:
                    trial = dict(self.env)
                    trial["DISPLAY"] = d
                    geom, err = probe_display(self.xdotool, trial)
                    if geom is not None:
                        self.env = trial
                        print("DISPLAY detectado automaticamente: %s" % d)
                        break
            if geom is None:
                self.x11_msg = (
                    "AVISO: não consegui falar com o X11 (DISPLAY=%s).\n"
                    "       %s\n"
                    "       Abra o Termux:X11 e/ou rode com: --display :0"
                    % (self.env.get("DISPLAY") or "vazio", err or "erro desconhecido")
                )
            else:
                self.x11_ok = True
                self.x11_msg = "X11 OK: display %s (%s)" % (
                    self.env.get("DISPLAY"),
                    geom,
                )
        self.native = None
        if not self.dry and self.x11_ok:
            try:
                self.native = X11Native(self.env.get("DISPLAY"))
            except Exception as e:
                print(
                    "AVISO: injeção nativa (XTEST) indisponível: %s\n"
                    "       Usando xdotool — o mouse fica mais lento." % e,
                    flush=True,
                )
        self.lock = threading.Lock()
        self.warn_lock = threading.Lock()
        self.warned = set()
        self.px = 0
        self.py = 0
        self.alive = True
        threading.Thread(target=self._flusher, daemon=True).start()

    def _run(self, *args):
        if self.dry:
            print("[dry] xdotool " + " ".join(args), flush=True)
            return
        if self.verbose:
            print("  xdotool " + " ".join(args), flush=True)
        try:
            r = subprocess.run(
                [self.xdotool] + list(args),
                env=self.env,
                stdout=subprocess.DEVNULL,
                stderr=subprocess.PIPE,
                text=True,
                timeout=5,
            )
        except Exception as e:
            print("  xdotool erro:", e, flush=True)
            return
        if r.returncode != 0:
            name = args[0]
            with self.warn_lock:
                first = name not in self.warned
                self.warned.add(name)
            if first:
                msg = (r.stderr or "").strip().replace("\n", " ")
                print(
                    "  xdotool %s falhou (DISPLAY=%s): %s"
                    % (
                        name,
                        self.env.get("DISPLAY") or "vazio",
                        msg or ("código %d" % r.returncode),
                    ),
                    flush=True,
                )

    def _flusher(self):
        # Só é usado no modo de compatibilidade (xdotool). Com XTEST nativo o
        # movimento é aplicado na hora, sem atraso de 1/30 s.
        while self.alive:
            time.sleep(1.0 / 60.0)
            if self.native is not None:
                continue
            with self.lock:
                dx, dy = self.px, self.py
                self.px = self.py = 0
            if dx or dy:
                self._run("mousemove_relative", "--", str(dx), str(dy))

    def move(self, dx, dy):
        try:
            dx = int(dx)
            dy = int(dy)
        except Exception:
            return
        if not dx and not dy:
            return
        if self.native is not None:
            self.native.relative(dx, dy)
            return
        with self.lock:
            self.px = max(-1500, min(1500, self.px + dx))
            self.py = max(-1500, min(1500, self.py + dy))

    def click(self, b):
        try:
            b = int(b)
        except Exception:
            return
        if b not in (1, 2, 3, 4, 5):
            return
        if self.native is not None:
            self.native.click(b)
        else:
            self._run("click", str(b))

    def down(self, b):
        try:
            b = int(b)
        except Exception:
            return
        if b not in (1, 2, 3):
            return
        if self.native is not None:
            self.native.button(b, True)
        else:
            self._run("mousedown", str(b))

    def up(self, b):
        try:
            b = int(b)
        except Exception:
            return
        if b not in (1, 2, 3):
            return
        if self.native is not None:
            self.native.button(b, False)
        else:
            self._run("mouseup", str(b))

    def scroll(self, d):
        try:
            b = 4 if int(d) < 0 else 5
        except Exception:
            b = 5
        if self.native is not None:
            self.native.click(b)
        else:
            self._run("click", str(b))

    def key(self, k):
        k = str(k)
        if not KEY_RE.match(k):
            return
        if self.native is not None and self.native.combo(k):
            return
        self._run("key", "--", k)

    def keydown(self, k):
        k = str(k)
        if k in MODS:
            if self.native is not None:
                self.native.key(k, True)
            else:
                self._run("keydown", k)

    def keyup(self, k):
        k = str(k)
        if k in MODS:
            if self.native is not None:
                self.native.key(k, False)
            else:
                self._run("keyup", k)

    def type_text(self, s):
        s = str(s)[:600]
        if not s:
            return
        self._run("type", "--clearmodifiers", "--delay", "0", "--", s)

    def release_all(self):
        for k in MODS:
            if self.native is not None:
                self.native.key(k, False)
            else:
                self._run("keyup", k)
        for b in (1, 2, 3):
            if self.native is not None:
                self.native.button(b, False)
            else:
                self._run("mouseup", str(b))

    def stop(self):
        self.alive = False


def handle_client(conn, addr, inj, token, verbose):
    peer = "%s:%s" % (addr[0], addr[1])
    print("[+] conectou: " + peer, flush=True)
    f = conn.makefile("rwb")
    authed = token is None
    try:
        f.write(
            json.dumps({"t": "hello", "auth": authed}).encode("utf-8") + b"\n"
        )
        f.flush()
        for raw in f:
            raw = raw.strip()
            if not raw:
                continue
            try:
                msg = json.loads(raw.decode("utf-8", "replace"))
            except Exception:
                continue
            if not isinstance(msg, dict):
                continue

            t = msg.get("t")

            if not authed:
                if t == "auth" and str(msg.get("token", "")) == token:
                    authed = True
                    f.write(b'{"t":"ok"}\n')
                    f.flush()
                    print("[+] autenticado: " + peer, flush=True)
                else:
                    f.write(b'{"t":"error","msg":"senha"}\n')
                    f.flush()
                    print("[-] senha incorreta: " + peer, flush=True)
                    break
                continue

            if t == "move":
                inj.move(msg.get("dx", 0), msg.get("dy", 0))
            elif t == "click":
                inj.click(msg.get("b", 1))
            elif t == "down":
                inj.down(msg.get("b", 1))
            elif t == "up":
                inj.up(msg.get("b", 1))
            elif t == "scroll":
                inj.scroll(msg.get("d", 1))
            elif t == "key":
                inj.key(msg.get("k", ""))
            elif t == "kd":
                inj.keydown(msg.get("k", ""))
            elif t == "ku":
                inj.keyup(msg.get("k", ""))
            elif t == "type":
                inj.type_text(msg.get("s", ""))
            elif t == "ping":
                f.write(b'{"t":"pong"}\n')
                f.flush()
            elif t == "hello":
                if verbose:
                    print("[i] cliente: " + str(msg.get("name", "?")))
    except (ConnectionResetError, BrokenPipeError, OSError):
        pass
    except Exception as e:
        if verbose:
            print("[!] erro:", e)
    finally:
        inj.release_all()
        try:
            conn.close()
        except Exception:
            pass
        print("[-] saiu: " + peer, flush=True)


def main():
    ap = argparse.ArgumentParser(description="KGF Remote — receptor para Termux:X11")
    ap.add_argument("--port", type=int, default=8765)
    ap.add_argument("--bind", default="0.0.0.0")
    ap.add_argument("--token", default=None)
    ap.add_argument("--no-token", action="store_true")
    ap.add_argument("--display", default=None)
    ap.add_argument("--dry-run", action="store_true")
    ap.add_argument("--verbose", action="store_true")
    args = ap.parse_args()

    if args.no_token:
        token = None
    elif args.token is not None:
        token = str(args.token)
    else:
        token = "".join(random.choice("0123456789") for _ in range(4))

    inj = Injector(dry=args.dry_run, display=args.display, verbose=args.verbose)

    srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    srv.bind((args.bind, args.port))
    srv.listen(4)

    print("")
    print("  KGF Remote — receptor")
    print("  " + "-" * 38)
    print("  Escutando em %s:%d" % (args.bind, args.port))
    ips = local_ips()
    if ips:
        for ip in ips:
            print("  IP:     %s" % ip)
    else:
        print("  IP:     (não detectado — veja em Configurações > Wi-Fi)")
    print("  Display: %s" % (inj.env.get("DISPLAY") or "(não definido)"))
    if inj.x11_msg:
        print("  " + inj.x11_msg.replace("\n", "\n  "))
    if inj.native is not None:
        print("  Injeção: XTEST nativo (rápido)")
    elif not args.dry_run:
        print("  Injeção: xdotool (compatível, mais lento)")
    if token:
        print("  Senha:  %s" % token)
    else:
        print("  Senha:  (desligada — qualquer um na rede pode controlar!)")
    if args.dry_run:
        print("  Modo:   DRY-RUN (não executa xdotool)")
    print("  " + "-" * 38)
    print("  Deixe esta janela aberta. Ctrl+C para parar.")
    print("")

    try:
        while True:
            conn, addr = srv.accept()
            threading.Thread(
                target=handle_client,
                args=(conn, addr, inj, token, args.verbose),
                daemon=True,
            ).start()
    except KeyboardInterrupt:
        print("\nParando…")
    finally:
        inj.stop()
        try:
            srv.close()
        except Exception:
            pass


if __name__ == "__main__":
    main()
