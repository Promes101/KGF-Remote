# KGF Remote

**Transforme um celular Android em mouse + teclado de outro celular** que está
rodando o **Termux Desktop** (Termux:X11) — inclusive quando o desktop tem um
**Windows completo** dentro dele (QEMU/Wine/Box86 etc.).

![Ilustração do painel do KGF Remote](docs/preview.svg)

```
Celular A (controle)  ──Wi-Fi──►  Celular B (desktop)
  KGF-Remote.apk                    Termux + Termux:X11
  mouse + teclado                   kgf_receiver.py
                                      └─ XTEST/xdotool ──► X11
```

- **Celular A**: instala o APK e controla tudo pela tela Matrix.
- **Celular B**: roda o receptor em Python, que injeta os eventos no X11.

---

## 📥 Download

| Arquivo | Para quê |
|---|---|
| **[KGF-Remote.apk](https://github.com/Promes101/KGF-Remote/releases/latest/download/KGF-Remote.apk)** | aplicativo do celular de controle (Android 7+) |
| **[KGF-Remote-receiver.zip](https://github.com/Promes101/KGF-Remote/releases/latest/download/KGF-Remote-receiver.zip)** | receptor + scripts para o Termux do celular do desktop |

> Página de todas as versões:
> **https://github.com/Promes101/KGF-Remote/releases**

O APK é assinado com chave de **debug** (sideload). Instale por cima da versão
anterior para atualizar; seus dados de conexão são mantidos.

---

## 🚀 Passo a passo: instalar e usar

### O que você precisa

- **2 celulares Android** na mesma rede Wi-Fi (ou um hotspot de um deles).
- **Celular B** com **Termux** e **Termux:X11** e um desktop funcionando.
  Se ainda não tem, siga o guia:
  👉 **https://github.com/Promes101/KGF-descktop-installar**
- **Celular A** com o `KGF-Remote.apk` (link de download acima).

---

### 1) No celular do desktop (B): iniciar o receptor

Abra o **Termux** (o mesmo app que abre o Termux:X11) e instale as dependências:

```bash
pkg update
pkg install x11-repo xdotool python
```

Baixe o receptor direto da release:

```bash
pkg install curl unzip
curl -L -o kgf-receiver.zip https://github.com/Promes101/KGF-Remote/releases/latest/download/KGF-Remote-receiver.zip
unzip -o kgf-receiver.zip
cd kgf-receiver
chmod +x start-receiver.sh diagnostico.sh
```

Teste o ambiente (opcional, mas recomendado):

```bash
bash diagnostico.sh
```

Inicie o receptor:

```bash
bash start-receiver.sh
```

Ele mostra algo assim — **anote o IP e a senha**:

```
  KGF Remote — receptor
  --------------------------------------
  Escutando em 0.0.0.0:8765
  IP:     192.168.1.23
  Display: :0
  X11 OK: display :0 (1080 2400)
  Senha:  4821
  Injeção: XTEST nativo (rápido)
  --------------------------------------
```

**Deixe essa janela aberta.** O `start-receiver.sh` ativa o `termux-wake-lock`
para o Android não matar o processo quando a tela apagar.

> Se `X11 OK` não aparecer, abra o **Termux:X11** e rode:
> `bash start-receiver.sh --display :0`

---

### 2) No celular de controle (A): instalar o app

1. Baixe o **KGF-Remote.apk** no celular (link de download acima).
2. Abra o arquivo baixado.
3. Se o Android pedir, permita **instalar apps desconhecidos** para o navegador
   ou gerenciador de arquivos.
4. Se aparecer aviso do **Play Protect**, toque em **“Instalar mesmo assim”**.

---

### 3) Conectar os dois celulares

1. Coloque os dois na mesma rede:
   - o **celular B** pode ligar o **roteador Wi-Fi (hotspot)** e o A conectar
     nele; **ou**
   - os dois no mesmo Wi-Fi de casa (se o roteador não isolar os clientes).
2. Abra o **KGF Remote** no celular A.
3. Preencha:
   - **IP**: o que o receptor mostrou (ex.: `192.168.1.23`)
   - **Porta**: `8765`
   - **Senha**: a senha de 4 dígitos do receptor
   - **Sensibilidade**: comece com `3x` (pode mudar depois)
4. Toque em **Conectar**.

A tela gira para paisagem, entra em tela cheia e abre o painel Matrix.

> **“Senha incorreta”** → confira a senha no Termux.
> **“Aguardando o receptor”** → a senha não foi preenchida ou o IP está errado.
> Use sempre o IP que o **receptor** imprime.

---

### 4) Usar o controle

#### Área do mouse (centro, Matrix)

- **1 dedo arrastando** = mover o ponteiro
- **1 toque** = clique esquerdo
- **2 dedos arrastando** = rolagem
- **2 dedos, toque rápido** = clique direito
- Ao encostar, aparece uma **mira em cruz** no ponto do dedo

#### Botões da esquerda (mouse)

| Botão | Ação |
|---|---|
| **1 ESQ** | botão esquerdo |
| **2 DIR** | botão direito |
| **3 MEIO** | botão do meio |

**Segure o dedo no botão** para mantê-lo pressionado — é assim que se arrasta
uma janela, se seleciona texto ou se redimensiona. Dá para **segurar mais de um
botão ao mesmo tempo** (por exemplo, ESQ + DIR) para combinações e cliques
simultâneos.

#### Botões da direita (teclado)

- **▲ ▼ ◀ ▶** = setas (segurar repete)
- **⏎ ENTER** no meio

As setas também aceitam **vários dedos ao mesmo tempo** (por exemplo, ▲ + ▶
para andar na diagonal).

#### Teclado

Toque em **Teclado** no topo. O teclado ocupa a tela toda e mostra apenas os
botões **✕ SAIR DO TECLADO** e **LED**.

- **ABC / 123 / Fn** trocam de camada (símbolos, F1–F12, setas, Esc, Tab…)
- **⇧ Shift** uma vez = maiúscula; toque duplo = **Caps Lock**
- **Ctrl / Alt / ⊞ Win** ficam travados até tocar de novo (atalhos)
- **Backspace** segura e repete
- **Acentos**: toque em `´` `` ` `` `^` `~` `¨` e depois na vogal
- **Vários dedos** podem segurar teclas diferentes ao mesmo tempo
- **LED** alterna a iluminação RGB: **TOQUE** (acende só a tecla pressionada),
  **SEMPRE** (todas as teclas brilham em cores diferentes) e **OFF**
- **🔊 / 🔇** no topo liga/desliga o som das teclas
- O botão **Voltar** do Android fecha o teclado; apertando de novo, desconecta

#### Mouse flutuante (o rato verde)

Depois de conectar, toque em **🖱 Flut.** no topo. O app pede a permissão
**Exibir sobre outros apps**; aceite e volte ao KGF Remote. Um **rato verde**
aparece por cima de qualquer aplicativo, igual aos pets do KGF Pet, e
**continua controlando o desktop mesmo quando você sai do KGF Remote** (Home,
outro app, recentes…).

- **Arraste o rato** para qualquer canto da tela: o rato acompanha o dedo e o
  ponteiro do desktop se move junto
- **Toque** = clique esquerdo
- **Segure** (toque longo) = clique direito
- **2 dedos arrastando** = rolagem
- **2 dedos, toque rápido** = clique direito
- A bolinha no canto do rato mostra o estado: **verde** conectado, **amarela**
  conectando, **vermelha** erro
- Se estiver sem conexão, **toque no rato** para ver o último erro
- A notificação **Mouse flutuante KGF** tem **Abrir app** e **Desligar**
- O botão **🖱 Flut.** no app também liga/desliga; **Sair** desliga

Ele usa a **mesma senha** e abre uma **conexão própria** com o receptor, então
pode ficar ligado junto com a tela normal do controle. A posição do rato e a
sensibilidade ficam salvas.

> O receptor aceita vários clientes ao mesmo tempo; a conexão do rato verde não
> derruba a do app.

#### Sair

Toque em **Sair** no topo (ou use o Voltar do Android) para desconectar e
voltar à tela de conexão. O **Sair** também desliga o mouse flutuante.

---

### 5) Atualizar depois

- **App**: baixe o APK novo e instale por cima (mesma assinatura).
- **Receptor**: baixe o `KGF-Remote-receiver.zip` novo e substitua a pasta.

---

## 📶 Wi-Fi: quem liga o quê?

Qualquer um dos dois pode ligar o hotspot; o outro conecta nele.

**Opção A — o celular do desktop liga o hotspot (recomendado)**

1. No celular B: Configurações → Roteador Wi-Fi / Compartilhar internet.
2. No celular A: conecte-se a essa rede.
3. Use o IP que o receptor mostrar.

**Opção B — o celular de controle liga o hotspot**

1. No celular A: ative o roteador Wi-Fi.
2. No celular B: conecte-se a ele.
3. Use o IP que o receptor mostrar.

**Opção C — os dois no mesmo Wi-Fi de casa**

Funciona, mas alguns roteadores usam “isolamento de clientes” (AP isolation) e
bloqueiam a comunicação. Se não conectar, use A ou B.

> Se ligar o hotspot **depois** de abrir o receptor, feche e abra o receptor de
> novo para ele mostrar o IP atualizado.

---

## ✨ Novidades da versão 1.9

- **O mouse flutuante agora roda em um processo separado** (`:floating`): se o
  rato tiver qualquer problema, **o app não congela** e continua respondendo.
  O botão **🖱 Flut.** e a notificação **Desligar** continuam funcionando.
- **Ativação protegida**: cada etapa (permissão, início do serviço, conexão) é
  registrada; se o serviço não subir em alguns segundos, o app avisa em vez de
  ficar parado.
- **Diagnóstico no Downloads**: o app grava
  `Downloads/kgf-remote-log-app.txt` e `Downloads/kgf-remote-log-mouse.txt`.
  Se algo falhar, esses arquivos mostram exatamente onde parou.
- **Eventos do rato enviados fora da thread principal**: se o Wi-Fi engasgar,
  arrastar/clicar não prende mais a interface.
- Correção do estado “ligado fantasma”: o app só mostra **🖱 ON** quando o
  serviço realmente está rodando.

## ✨ Novidades da versão 1.8

- **Rato verde flutuante**: um mouse em forma de rato que fica sobre os outros
  apps e pode ser arrastado para qualquer canto da tela, como os pets do KGF
  Pet. Continua controlando o desktop depois de sair do KGF Remote.
- **Toque = clique esquerdo**, **segurar = clique direito**, **2 dedos =
  rolagem**; a bolinha de estado mostra conectado/conectando/erro.
- **Conexão própria** com o receptor, com reconexão automática, posição e
  sensibilidade salvas e notificação com ação **Desligar**.

## ✨ Novidades da versão 1.6

- **Vários botões ao mesmo tempo**: dá para segurar dois ou mais botões do
  mouse e várias setas com dedos diferentes, sem soltar os outros.
- **Teclado com iluminação RGB**: o botão **LED** alterna entre **TOQUE**
  (acende apenas a tecla pressionada), **SEMPRE** (todas as teclas brilham em
  cores diferentes) e **OFF**. A escolha fica salva no aparelho.
- **Teclado multitoque**: é possível segurar teclas diferentes ao mesmo tempo.

## ✨ Novidades da versão 1.5

- **Tela única de controle**: ao conectar, o painel já abre em paisagem e tela
  cheia, com visual hacker preto e verde. Não existe mais botão de “modo
  digital”.
  - **Centro**: mouse com chuva Matrix (letras/números/símbolos), máscara
    Anonymous desenhada com letras e mira em cruz no toque.
  - **Esquerda**: botões **1 ESQ**, **2 DIR** e **3 MEIO** (segurar mantém).
  - **Direita**: setas ▲ ▼ ◀ ▶ e **Enter** no meio.
  - **Topo**: conexão, **🔊**, **Teclado** e **Sair**.
- **Teclado em tela cheia**, sem Gboard, com apenas o botão **✕ SAIR DO TECLADO**.
- **Clique direito** com dois dedos; rolagem com dois dedos.
- Ao sair, a rotação volta ao normal e as barras do sistema reaparecem.

Versões anteriores trouxeram o teclado próprio (1.3) e a injeção XTEST rápida
com sensibilidade até 10x (1.2).

---

## ⚙️ Opções do receptor

| Opção | Para quê |
|---|---|
| `--port 8765` | muda a porta |
| `--token 1234` | define a senha manualmente |
| `--no-token` | desliga a senha (não recomendado) |
| `--display :0` | força o display do Termux:X11 |
| `--dry-run` | mostra os eventos sem executar (teste) |
| `--verbose` | mostra cada comando `xdotool` |

Exemplos:

```bash
bash start-receiver.sh --token 1234
bash start-receiver.sh --display :0
bash start-receiver.sh --dry-run
```

---

## 🧰 Solução de problemas

- **`xdotool não encontrado`** → `pkg install x11-repo xdotool`
- **Conectou mas o mouse não mexe** → rode `bash diagnostico.sh` no Termux.
  Se aparecer `AVISO: não consegui falar com o X11`, abra o Termux:X11 e rode
  `bash start-receiver.sh --display :0`.
- **Instalou Linux (proot) e roda o receptor dentro dele** → rode o receptor
  **no Termux**, fora da distro, para o `xdotool` alcançar o Termux:X11.
- **Diz “Senha incorreta”** → use a senha de 4 dígitos que o receptor mostra
  (ela muda a cada início, a menos que use `--token 1234`).
- **O rato verde não aparece** → permita **Exibir sobre outros apps** para o
  KGF Remote nas configurações do Android; depois toque em **🖱 Flut.** de novo.
- **O rato verde fica vermelho ou “sem conexão”** → confira o **IP** e a
  **senha**, e deixe o receptor aberto no Termux. O rato abre uma segunda
  conexão; use o `KGF-Remote-receiver.zip` mais recente (o receptor atual aceita
  vários clientes ao mesmo tempo). Toque no rato para ver a mensagem de erro.
- **O rato se move mas o ponteiro do desktop não** → rode `bash diagnostico.sh`
  no Termux e confira o display do Termux:X11 (`--display :0`).
- **O app travou ou o rato não iniciou** → abra o gerenciador de arquivos e veja
  `Downloads/kgf-remote-log-app.txt` e `Downloads/kgf-remote-log-mouse.txt`; a
  última linha mostra onde parou. Isso não afeta o uso normal e pode ser
  apagado quando quiser.
- **Fica em “Aguardando o receptor”** → preencha o campo **Senha**.
- **Não conecta** → veja se os dois estão na mesma rede; teste com o hotspot do
  próprio celular (veja “Wi-Fi: quem liga o quê?”).
- **Não consigo arrastar uma janela** → posicione o ponteiro na barra de título
  e **segure o botão 1 ESQ** enquanto arrasta na área Matrix.
- **Modificador ficou preso** → toque de novo no botão (Ctrl/Alt/Shift/Win) ou
  desconecte/reconecte.
- **Mouse lento** → o banner do receptor precisa mostrar
  `Injeção: XTEST nativo (rápido)`. Se mostrar `Injeção: xdotool`, rode
  `pkg install x11-repo xdotool` (traz `libXtst`).
- **Teclas estranhas/acentos** → em alguns apps o `xdotool type` varia; para
  atalhos use as teclas especiais (Ctrl+C etc.).
- **Mouse não chega na janela do Windows** → clique uma vez na janela para dar
  foco; depois use a área Matrix.

---

## 🔒 Segurança

- O receptor escuta apenas na rede local. Use a senha (token) e **não exponha a
  porta 8765 na internet**.
- Para usar fora de casa, prefira **Tailscale** nos dois celulares ou um túnel
  SSH; nunca abra a porta no roteador.
- O APK é assinado com chave de **debug** (uso pessoal/sideload); não serve para
  publicar na Play Store.

---

## 🛠️ Compilar o APK

Requisitos no Termux:

```bash
pkg install openjdk-21 aapt2 d8 apksigner zip unzip
```

O build usa o `android.jar` da **API 34**. Coloque-o em:

```
sdk/android-34/android.jar
```

(baixe o *Android SDK Platform 34* no gerenciador do Android Studio ou copie de
um SDK que você já tenha). Depois:

```bash
bash build.sh
```

Saída: `KGF-Remote.apk` na raiz do projeto.

---

## 📁 Estrutura

```
kgf-remote/
├── app/
│   ├── AndroidManifest.xml
│   ├── assets/index.html          # interface (mouse Matrix + teclado)
│   ├── assets/snd/                # sons das teclas
│   ├── res/                       # ícone e nome
│   └── src/com/kgf/remote/MainActivity.java
├── receiver/
│   ├── kgf_receiver.py            # roda no Termux do desktop
│   ├── start-receiver.sh          # inicia o receptor
│   ├── diagnostico.sh             # testa X11, xdotool e IPs
│   └── LEIA-ME.txt                # instruções rápidas
├── docs/preview.svg               # ilustração do layout
├── build.sh
└── README.md
```

---

## 🔗 Projetos relacionados

- **Desktop Linux no Android** (Termux + Termux:X11):
  https://github.com/Promes101/KGF-descktop-installar
- **AntiGem no Android**:
  https://github.com/Promes101/KGF-antigem-install

---

Feito para uso pessoal e aprendizado. Se ajudar, deixe uma ⭐ no repositório.
