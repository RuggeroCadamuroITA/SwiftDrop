# ⚡ SwiftDrop — Trasferimento File Ultra-Rapido

Alternativa a QuickShare che funziona **sempre**, anche senza internet.

---

## 🌐 Canali supportati (in ordine di priorità)

| # | Canale | Velocità | Requisiti |
|---|--------|----------|-----------|
| 1 | **WiFi / LAN** | 50–900 MB/s | Stessa rete WiFi/Ethernet |
| 2 | **Bluetooth** | 1–3 MB/s | Nessuna rete necessaria |

> Il canale 1 viene usato automaticamente se disponibile.  
> Il canale 2 è il fallback quando non c'è rete.

---

## 🚀 Installazione rapida (Windows)

### Metodo A — Esegui direttamente con Python

```bat
pip install customtkinter Pillow "qrcode[pil]"
python swiftdrop.py
```

### Metodo B — Crea .exe autonomo

```bat
build_windows.bat
```
L'eseguibile sarà in `dist\SwiftDrop.exe` — nessun Python richiesto.

---

## 🔵 Abilitare Bluetooth

Il Bluetooth richiede `pybluez`:

```bat
:: Prima installa Microsoft C++ Build Tools da:
:: https://visualstudio.microsoft.com/visual-cpp-build-tools/

pip install pybluez
```

Poi riavvia SwiftDrop — il canale BT apparirà automaticamente.

---

## 📖 Utilizzo

1. **Avvia SwiftDrop** su entrambi i PC
2. **Scegli canale**: WiFi/LAN (veloce) o Bluetooth (fallback)
3. Il dispositivo remoto appare automaticamente nella lista sinistra
4. **Seleziona file** con drag & drop o con il pulsante
5. Clicca **Invia ⚡**
6. Il destinatario accetta la richiesta → trasferimento inizia

---

## 🔒 Sicurezza

- Trasferimento **diretto peer-to-peer** — nessun cloud, nessun server esterno
- Il destinatario **deve sempre accettare** il file esplicitamente
- Traffico confinato alla rete locale / Bluetooth

---

## 📁 Cartella di salvataggio predefinita

`~/Downloads/SwiftDrop/`

Modificabile dall'app in qualsiasi momento.

---

## ⚙️ Porte di rete usate

| Porta | Protocollo | Uso |
|-------|------------|-----|
| 55100 | UDP | Discovery dispositivi |
| 55101 | TCP | Trasferimento file |

> Se hai un firewall, apri queste porte per SwiftDrop.

---

## 🤖 Versione Android

Coming soon — stessa app, interfaccia mobile.
