# ⚡ SwiftDrop - Fast & Local File Transfer

![Python](https://img.shields.io/badge/Python-3.9+-blue.svg?logo=python&logoColor=white)
![Android](https://img.shields.io/badge/Android-Companion_App-3DDC84.svg?logo=android&logoColor=white)
![UI](https://img.shields.io/badge/UI-CustomTkinter-2ea44f.svg)
![License](https://img.shields.io/badge/License-MIT-yellow.svg)

**SwiftDrop** è un'applicazione open-source per il trasferimento rapido di file tra PC (Windows/Linux/Mac) e dispositivi Android. Non richiede internet: utilizza la tua rete locale (LAN/WiFi) o il Bluetooth (BLE) per inviare file alla massima velocità possibile.

---

## ✨ Funzionalità Principali

*   **🌐 Trasferimento LAN/WiFi:** Sfrutta la massima larghezza di banda della tua rete locale per trasferimenti fulminei.
*   **🔵 Supporto Bluetooth (BLE):** Non c'è WiFi? Nessun problema. Usa il Bluetooth come canale di fallback (tramite la libreria `bleak`).
*   **📱 App Android Dedicata:** Ricevi e invia file facilmente dal tuo smartphone verso il PC e viceversa.
*   **🎯 Drag & Drop:** Interfaccia Desktop moderna e intuitiva. Trascina i file per inviarli istantaneamente.
*   **🔍 Auto-Discovery:** Nessun indirizzo IP da digitare. I dispositivi si trovano automaticamente all'interno della stessa rete o raggio Bluetooth.
*   **🌙 Dark Mode:** Bellissima interfaccia scura nativa costruita con `customtkinter`.

---

## 📸 Screenshot

*(Aggiungi qui le immagini del tuo programma e dell'app Android. Es: `![Desktop](link_immagine.png)`)*

| Desktop App (Windows/Mac/Linux) | Android Companion App |
|:---:|:---:|
| *Aggiungi screen desktop* | *Aggiungi screen android* |

---

## 🚀 Installazione e Setup

Il progetto è diviso in due parti: il **Client Desktop** (Python) e l'**App Android**.

### 💻 1. Client Desktop (Python)

Assicurati di avere Python 3.9+ installato. Apri il terminale ed esegui:

```bash
# Clona il repository
git clone https://github.com/RuggeroCadamuroITA/SwiftDrop.git
cd SwiftDrop

# Installa le dipendenze richieste
pip install customtkinter bleak Pillow qrcode

# Avvia l'applicazione
python swiftdrop.py
