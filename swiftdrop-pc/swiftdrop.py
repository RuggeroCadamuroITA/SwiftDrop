"""
SwiftDrop - Fast File Transfer App
Canali supportati: LAN/WiFi → WiFi Hotspot (QR) → Bluetooth
"""

import tkinter as tk
import customtkinter as ctk
from tkinter import filedialog, messagebox
import threading
import socket
import struct
import os
import json
import time
import asyncio
import subprocess
import sys
import ipaddress
from pathlib import Path
import qrcode
from PIL import Image, ImageTk

# Tentativo di importazione di Bleak
try:
    from bleak import BleakScanner, BleakClient
    BLEAK_AVAILABLE = True
except ImportError:
    BLEAK_AVAILABLE = False

# ── Costanti ──────────────────────────────────────────────────────────────────
DISCOVERY_PORT   = 55100
TRANSFER_PORT    = 55101
BT_UUID          = "00001101-0000-1000-8000-00805f9b34fb"
CHUNK            = 65536
APP_NAME         = "SwiftDrop"
VERSION          = "1.0.0"

# ── Palette ───────────────────────────────────────────────────────────────────
CLR = {
    "bg":        "#0D0D0F",
    "panel":     "#141418",
    "card":      "#1C1C22",
    "border":    "#2A2A35",
    "accent":    "#00E5FF",
    "accent2":   "#7B2FFF",
    "success":   "#00C853",
    "warn":      "#FFB300",
    "danger":    "#FF3D00",
    "text":      "#F0F0F5",
    "muted":     "#6B6B80",
    "hover":     "#232330",
}


# ══════════════════════════════════════════════════════════════════════════════
#  NETWORKING – Discovery UDP
# ══════════════════════════════════════════════════════════════════════════════
class DiscoveryService:
    def __init__(self, device_name: str, on_peer_found):
        self.device_name  = device_name
        self.on_peer_found = on_peer_found
        self._running     = False
        self._sock        = None
        self.peers: dict  = {}   # ip → {name, last_seen}

    def start(self):
        self._running = True
        threading.Thread(target=self._broadcast_loop, daemon=True).start()
        threading.Thread(target=self._listen_loop,    daemon=True).start()

    def stop(self):
        self._running = False
        if self._sock:
            try: self._sock.close()
            except: pass

    def _make_payload(self) -> bytes:
        info = json.dumps({"name": self.device_name, "port": TRANSFER_PORT, "app": APP_NAME})
        return info.encode()

    def _broadcast_loop(self):
        while self._running:
            try:
                s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
                s.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
                s.settimeout(1)
                s.sendto(self._make_payload(), ("<broadcast>", DISCOVERY_PORT))
                s.close()
            except Exception:
                pass
            time.sleep(2)

    def _listen_loop(self):
        try:
            self._sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            self._sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            self._sock.bind(("", DISCOVERY_PORT))
            self._sock.settimeout(1)
        except Exception as e:
            print(f"[Discovery] bind error: {e}")
            return

        while self._running:
            try:
                data, (ip, _) = self._sock.recvfrom(1024)
                if ip == self._get_local_ip():
                    continue
                info = json.loads(data.decode())
                if info.get("app") != APP_NAME:
                    continue
                is_new = ip not in self.peers
                self.peers[ip] = {"name": info["name"], "last_seen": time.time(), "ip": ip}
                if is_new:
                    self.on_peer_found(self.peers[ip])
            except socket.timeout:
                # Rimuovi peer scaduti (>6 sec)
                now = time.time()
                dead = [k for k, v in self.peers.items() if now - v["last_seen"] > 6]
                for k in dead:
                    del self.peers[k]
            except Exception:
                pass

    @staticmethod
    def _get_local_ip() -> str:
        try:
            s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            s.connect(("8.8.8.8", 80))
            ip = s.getsockname()[0]
            s.close()
            return ip
        except:
            return "127.0.0.1"


# ══════════════════════════════════════════════════════════════════════════════
#  NETWORKING – TCP Transfer
# ══════════════════════════════════════════════════════════════════════════════
class TransferServer:
    """Ascolta connessioni in entrata e riceve file."""
    def __init__(self, save_dir: str, on_progress, on_complete, on_request):
        self.save_dir    = save_dir
        self.on_progress = on_progress
        self.on_complete = on_complete
        self.on_request  = on_request   # callback(ip, filename) → bool (accept?)
        self._running    = False

    def start(self):
        self._running = True
        threading.Thread(target=self._serve, daemon=True).start()

    def stop(self):
        self._running = False

    def _serve(self):
        try:
            srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
            srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            srv.bind(("", TRANSFER_PORT))
            srv.listen(5)
            srv.settimeout(1)
        except Exception as e:
            print(f"[Server] bind error: {e}")
            return
        while self._running:
            try:
                conn, (ip, _) = srv.accept()
                threading.Thread(target=self._handle, args=(conn, ip), daemon=True).start()
            except socket.timeout:
                pass
            except Exception:
                pass

    def _handle(self, conn: socket.socket, ip: str):
        try:
            # Header: 4 byte nome_len, nome, 8 byte file_size
            raw = self._recv_exact(conn, 4)
            name_len = struct.unpack("!I", raw)[0]
            filename = self._recv_exact(conn, name_len).decode()
            raw = self._recv_exact(conn, 8)
            file_size = struct.unpack("!Q", raw)[0]

            # Chiedi all'utente se accettare
            accepted = self.on_request(ip, filename, file_size)
            conn.sendall(b"\x01" if accepted else b"\x00")
            if not accepted:
                conn.close()
                return

            # Ricevi dati
            dest = os.path.join(self.save_dir, filename)
            received = 0
            with open(dest, "wb") as f:
                while received < file_size:
                    chunk = conn.recv(min(CHUNK, file_size - received))
                    if not chunk:
                        break
                    f.write(chunk)
                    received += len(chunk)
                    self.on_progress(received, file_size, filename, "rx")
            self.on_complete(dest, ip, "rx")
        except Exception as e:
            print(f"[Server] handle error: {e}")
        finally:
            conn.close()

    @staticmethod
    def _recv_exact(sock, n):
        buf = b""
        while len(buf) < n:
            chunk = sock.recv(n - len(buf))
            if not chunk:
                raise ConnectionError("socket closed")
            buf += chunk
        return buf


class TransferClient:
    """Invia file a un peer."""
    @staticmethod
    def send(ip: str, filepath: str, on_progress, on_complete, on_error):
        threading.Thread(
            target=TransferClient._do_send,
            args=(ip, filepath, on_progress, on_complete, on_error),
            daemon=True
        ).start()

    @staticmethod
    def _do_send(ip, filepath, on_progress, on_complete, on_error):
        try:
            filename  = os.path.basename(filepath)
            file_size = os.path.getsize(filepath)
            name_enc  = filename.encode()

            conn = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
            conn.settimeout(10)
            conn.connect((ip, TRANSFER_PORT))

            # Invia header
            conn.sendall(struct.pack("!I", len(name_enc)))
            conn.sendall(name_enc)
            conn.sendall(struct.pack("!Q", file_size))

            # Attendi accettazione
            resp = conn.recv(1)
            if resp != b"\x01":
                on_error("Trasferimento rifiutato dal destinatario.")
                conn.close()
                return

            # Invia file
            sent = 0
            with open(filepath, "rb") as f:
                while sent < file_size:
                    chunk = f.read(CHUNK)
                    if not chunk:
                        break
                    conn.sendall(chunk)
                    sent += len(chunk)
                    on_progress(sent, file_size, filename, "tx")
            conn.close()
            on_complete(filepath, ip, "tx")
        except Exception as e:
            on_error(str(e))


# ══════════════════════════════════════════════════════════════════════════════
#  BLUETOOTH  —  Implementazione con Bleak (Bluetooth Low Energy)
# ══════════════════════════════════════════════════════════════════════════════
class BluetoothTransfer:
    """
    Gestione Bluetooth tramite Bleak (BLE).
    Supporta la scansione e l'invio dati (come Client). 
    Bleak non supporta la creazione di un Server GATT in Python facilmente, 
    quindi la ricezione BT nativa in SwiftDrop viene inibita.
    """
    available = BLEAK_AVAILABLE
    _loop = None
    _loop_thread = None

    # UUID fittizio usato per l'invio via BLE
    CHAR_UUID = "0000ffe1-0000-1000-8000-00805f9b34fb" 

    @staticmethod
    def check() -> bool:
        if BluetoothTransfer.available and BluetoothTransfer._loop is None:
            # Crea e avvia un event loop asincrono in background dedicato a bleak
            BluetoothTransfer._loop = asyncio.new_event_loop()
            BluetoothTransfer._loop_thread = threading.Thread(
                target=BluetoothTransfer._loop.run_forever,
                daemon=True
            )
            BluetoothTransfer._loop_thread.start()
        return BluetoothTransfer.available

    @staticmethod
    def scan_devices() -> list:
        if not BluetoothTransfer.available: 
            return []
        try:
            future = asyncio.run_coroutine_threadsafe(
                BleakScanner.discover(timeout=5.0),
                BluetoothTransfer._loop
            )
            devices = future.result(timeout=6.0)
            return [(d.address, d.name or "Sconosciuto") for d in devices]
        except Exception as e:
            print(f"[BT scan] Errore: {e}")
            return []

    @staticmethod
    def send_file(addr: str, filepath: str, on_progress, on_complete, on_error):
        if not BluetoothTransfer.available:
            on_error("La libreria Bleak non è installata o disponibile.")
            return
        threading.Thread(
            target=lambda: asyncio.run_coroutine_threadsafe(
                BluetoothTransfer._async_send(addr, filepath, on_progress, on_complete, on_error),
                BluetoothTransfer._loop
            ), daemon=True
        ).start()

    @staticmethod
    async def _async_send(addr, filepath, on_progress, on_complete, on_error):
        try:
            filename  = os.path.basename(filepath)
            file_size = os.path.getsize(filepath)

            async with BleakClient(addr, timeout=15.0) as client:
                name_enc = filename.encode()
                header = struct.pack("!I", len(name_enc)) + name_enc + struct.pack("!Q", file_size)

                # Invia header (ATTENZIONE: Fallirà se il device ricevente non espone CHAR_UUID)
                await client.write_gatt_char(BluetoothTransfer.CHAR_UUID, header, response=True)

                sent = 0
                chunk_size = 256  # I payload BLE devono essere piccoli (limiti MTU)
                
                with open(filepath, "rb") as f:
                    while sent < file_size:
                        chunk = f.read(chunk_size)
                        if not chunk: 
                            break
                        await client.write_gatt_char(BluetoothTransfer.CHAR_UUID, chunk, response=False)
                        sent += len(chunk)
                        on_progress(sent, file_size, filename, "bt_tx")

            on_complete(filepath, addr, "bt_tx")
        except Exception as e:
            on_error(f"Errore Bleak: {e}\n(Verifica che il device ricevente esponga il servizio {BluetoothTransfer.CHAR_UUID})")

    @staticmethod
    def start_server(save_dir, on_progress, on_complete, on_request):
        # Bleak è un Client BLE, non può fungere da Server GATT per mettersi in ascolto.
        # Questa funzione viene mantenuta in bypass per non rompere il resto della GUI.
        print("[BT Server] Bleak non supporta la ricezione file (Server GATT). Ricezione ignorata.")
        pass


# ══════════════════════════════════════════════════════════════════════════════
#  GUI
# ══════════════════════════════════════════════════════════════════════════════
class SwiftDropApp(ctk.CTk):
    def __init__(self):
        super().__init__()
        ctk.set_appearance_mode("dark")
        ctk.set_default_color_theme("dark-blue")

        self.title(f"{APP_NAME} {VERSION}")
        self.geometry("1000x680")
        self.minsize(800, 560)
        self.configure(fg_color=CLR["bg"])

        # Stato
        self.device_name  = socket.gethostname()
        self.save_dir     = str(Path.home() / "Downloads" / "SwiftDrop")
        os.makedirs(self.save_dir, exist_ok=True)
        self.peers        = {}          # ip/addr → info dict
        self.selected_peer = None
        self.selected_files = []
        self.channel      = "lan"       # "lan" | "bt"
        self.bt_available = BluetoothTransfer.check()
        self._transfer_active = False

        # Servizi
        self.discovery = DiscoveryService(self.device_name, self._on_peer_found)
        self.server    = TransferServer(
            self.save_dir,
            self._on_progress,
            self._on_transfer_complete,
            self._on_incoming_request
        )

        self._build_ui()
        self._start_services()

        self.protocol("WM_DELETE_WINDOW", self._on_close)

    # ── Build UI ──────────────────────────────────────────────────────────────
    def _build_ui(self):
        self.grid_columnconfigure(1, weight=1)
        self.grid_rowconfigure(0, weight=1)

        self._build_sidebar()
        self._build_main()

    def _build_sidebar(self):
        sb = ctk.CTkFrame(self, fg_color=CLR["panel"], width=260, corner_radius=0)
        sb.grid(row=0, column=0, sticky="nsew")
        sb.grid_propagate(False)
        sb.grid_rowconfigure(4, weight=1)

        # Logo
        logo_frame = ctk.CTkFrame(sb, fg_color="transparent")
        logo_frame.grid(row=0, column=0, pady=(24, 0), padx=20, sticky="ew")
        ctk.CTkLabel(logo_frame, text="⚡", font=("Segoe UI Emoji", 28)).pack(side="left")
        ctk.CTkLabel(logo_frame, text=" SwiftDrop",
                     font=("Segoe UI", 22, "bold"),
                     text_color=CLR["accent"]).pack(side="left")

        ctk.CTkLabel(sb, text=f"v{VERSION}", font=("Segoe UI", 11),
                     text_color=CLR["muted"]).grid(row=1, column=0, padx=20, sticky="w")

        # Canale
        ch_frame = ctk.CTkFrame(sb, fg_color=CLR["card"], corner_radius=10)
        ch_frame.grid(row=2, column=0, padx=14, pady=(20, 0), sticky="ew")
        ctk.CTkLabel(ch_frame, text="CANALE", font=("Segoe UI", 10, "bold"),
                     text_color=CLR["muted"]).pack(anchor="w", padx=12, pady=(10, 4))

        self.ch_lan_btn = self._ch_btn(ch_frame, "🌐  WiFi / LAN", "lan")
        self.ch_bt_btn  = self._ch_btn(ch_frame, "🔵  Bluetooth",  "bt")

        # Peers
        ctk.CTkLabel(sb, text="DISPOSITIVI", font=("Segoe UI", 10, "bold"),
                     text_color=CLR["muted"]).grid(row=3, column=0, padx=20, pady=(20, 4), sticky="w")

        self.peer_frame = ctk.CTkScrollableFrame(sb, fg_color="transparent", corner_radius=0)
        self.peer_frame.grid(row=4, column=0, padx=10, sticky="nsew")

        self._no_peer_lbl = ctk.CTkLabel(
            self.peer_frame, text="Cercando dispositivi…",
            font=("Segoe UI", 12), text_color=CLR["muted"], wraplength=200)
        self._no_peer_lbl.pack(pady=20)

        # Device name + save dir
        info_frame = ctk.CTkFrame(sb, fg_color=CLR["card"], corner_radius=10)
        info_frame.grid(row=5, column=0, padx=14, pady=14, sticky="ew")
        ctk.CTkLabel(info_frame, text="💻  " + self.device_name,
                     font=("Segoe UI", 12), text_color=CLR["text"]).pack(anchor="w", padx=12, pady=(10, 2))
        ctk.CTkButton(info_frame, text="📁  Cambia cartella salvataggio",
                      font=("Segoe UI", 11), fg_color="transparent",
                      hover_color=CLR["hover"], text_color=CLR["muted"],
                      anchor="w", command=self._change_save_dir).pack(fill="x", padx=4, pady=(0, 6))

    def _ch_btn(self, parent, label, ch_id):
        btn = ctk.CTkButton(
            parent, text=label, font=("Segoe UI", 13),
            fg_color=CLR["accent"] if self.channel == ch_id else "transparent",
            text_color=CLR["bg"] if self.channel == ch_id else CLR["text"],
            hover_color=CLR["hover"] if self.channel != ch_id else CLR["accent"],
            anchor="w", corner_radius=8,
            command=lambda c=ch_id: self._set_channel(c)
        )
        btn.pack(fill="x", padx=8, pady=3)
        return btn

    def _set_channel(self, ch):
        self.channel = ch
        for btn, cid in [(self.ch_lan_btn, "lan"), (self.ch_bt_btn, "bt")]:
            active = (cid == ch)
            btn.configure(
                fg_color=CLR["accent"] if active else "transparent",
                text_color=CLR["bg"] if active else CLR["text"],
                hover_color=CLR["hover"] if not active else CLR["accent"]
            )
        self._refresh_peers_ui()
        if ch == "bt" and not self.bt_available:
            self._show_bt_info()
        elif ch == "bt":
            self._scan_bt()

    def _build_main(self):
        main = ctk.CTkFrame(self, fg_color=CLR["bg"], corner_radius=0)
        main.grid(row=0, column=1, sticky="nsew", padx=0, pady=0)
        main.grid_rowconfigure(1, weight=1)
        main.grid_columnconfigure(0, weight=1)

        # Header
        hdr = ctk.CTkFrame(main, fg_color=CLR["panel"], corner_radius=0, height=56)
        hdr.grid(row=0, column=0, sticky="ew")
        hdr.grid_propagate(False)

        self.hdr_lbl = ctk.CTkLabel(hdr, text="Seleziona un dispositivo →",
                                    font=("Segoe UI", 15, "bold"), text_color=CLR["text"])
        self.hdr_lbl.pack(side="left", padx=20, pady=14)

        self.conn_dot = ctk.CTkLabel(hdr, text="●", font=("Segoe UI", 18),
                                     text_color=CLR["success"])
        self.conn_dot.pack(side="right", padx=12)
        ctk.CTkLabel(hdr, text="Rete attiva", font=("Segoe UI", 12),
                     text_color=CLR["muted"]).pack(side="right")

        # Drop zone
        self.drop_frame = ctk.CTkFrame(main, fg_color=CLR["card"],
                                       corner_radius=18, border_width=2,
                                       border_color=CLR["border"])
        self.drop_frame.grid(row=1, column=0, padx=24, pady=20, sticky="nsew")
        self.drop_frame.grid_rowconfigure(0, weight=1)
        self.drop_frame.grid_columnconfigure(0, weight=1)

        self._build_drop_zone(self.drop_frame)

        # Progress area
        self.prog_frame = ctk.CTkFrame(main, fg_color=CLR["panel"], corner_radius=14)
        self.prog_frame.grid(row=2, column=0, padx=24, pady=(0, 16), sticky="ew")
        self._build_progress(self.prog_frame)

        # Log
        log_wrap = ctk.CTkFrame(main, fg_color=CLR["panel"], corner_radius=14)
        log_wrap.grid(row=3, column=0, padx=24, pady=(0, 20), sticky="ew")
        ctk.CTkLabel(log_wrap, text="Log attività", font=("Segoe UI", 11, "bold"),
                     text_color=CLR["muted"]).pack(anchor="w", padx=14, pady=(8, 0))
        self.log_box = ctk.CTkTextbox(log_wrap, height=90, fg_color="transparent",
                                      font=("Consolas", 11), text_color=CLR["muted"],
                                      state="disabled")
        self.log_box.pack(fill="x", padx=10, pady=(0, 8))

    def _build_drop_zone(self, parent):
        inner = ctk.CTkFrame(parent, fg_color="transparent")
        inner.place(relx=0.5, rely=0.5, anchor="center")

        self.drop_icon = ctk.CTkLabel(inner, text="📂",
                                      font=("Segoe UI Emoji", 64))
        self.drop_icon.pack()

        self.drop_lbl = ctk.CTkLabel(inner,
                                     text="Trascina qui i file\noppure clicca per selezionare",
                                     font=("Segoe UI", 16), text_color=CLR["muted"],
                                     justify="center")
        self.drop_lbl.pack(pady=12)

        self.file_list_lbl = ctk.CTkLabel(inner, text="", font=("Segoe UI", 12),
                                          text_color=CLR["accent"], justify="center")
        self.file_list_lbl.pack()

        btn_row = ctk.CTkFrame(inner, fg_color="transparent")
        btn_row.pack(pady=16)

        ctk.CTkButton(btn_row, text="  Seleziona file",
                      font=("Segoe UI", 14, "bold"),
                      fg_color=CLR["accent2"], hover_color="#5A1FCC",
                      text_color="white", corner_radius=10, width=160,
                      command=self._browse_files).pack(side="left", padx=6)

        self.send_btn = ctk.CTkButton(btn_row, text="  Invia ⚡",
                                      font=("Segoe UI", 14, "bold"),
                                      fg_color=CLR["accent"], hover_color="#00B8CC",
                                      text_color=CLR["bg"], corner_radius=10, width=140,
                                      state="disabled", command=self._send_files)
        self.send_btn.pack(side="left", padx=6)

        # Drag & drop (tkinter nativo)
        parent.bind("<Button-1>", lambda e: self._browse_files())
        self.drop_frame.configure(cursor="hand2")

    def _build_progress(self, parent):
        parent.grid_columnconfigure(1, weight=1)
        ctk.CTkLabel(parent, text="Progresso", font=("Segoe UI", 12, "bold"),
                     text_color=CLR["muted"]).grid(row=0, column=0, columnspan=3,
                                                    padx=14, pady=(10, 2), sticky="w")
        self.prog_file_lbl = ctk.CTkLabel(parent, text="—",
                                          font=("Segoe UI", 12), text_color=CLR["text"])
        self.prog_file_lbl.grid(row=1, column=0, padx=14, pady=2, sticky="w")
        self.prog_bar = ctk.CTkProgressBar(parent, fg_color=CLR["border"],
                                           progress_color=CLR["accent"], height=12)
        self.prog_bar.grid(row=1, column=1, padx=8, pady=6, sticky="ew")
        self.prog_bar.set(0)
        self.prog_pct = ctk.CTkLabel(parent, text="0%", font=("Segoe UI", 12, "bold"),
                                     text_color=CLR["accent"], width=46)
        self.prog_pct.grid(row=1, column=2, padx=(0, 14))
        self.prog_speed = ctk.CTkLabel(parent, text="", font=("Segoe UI", 11),
                                       text_color=CLR["muted"])
        self.prog_speed.grid(row=2, column=0, columnspan=3, padx=14, pady=(0, 8), sticky="w")

    # ── Peers UI ──────────────────────────────────────────────────────────────
    def _refresh_peers_ui(self):
        for w in self.peer_frame.winfo_children():
            w.destroy()
        pool = self.peers.get(self.channel, {})
        if not pool:
            lbl = ctk.CTkLabel(self.peer_frame,
                               text="Nessun dispositivo trovato" if self.channel == "lan"
                               else "Nessun device BT rilevato",
                               font=("Segoe UI", 12), text_color=CLR["muted"], wraplength=200)
            lbl.pack(pady=20)
            return
        for key, info in pool.items():
            self._add_peer_card(key, info)

    def _add_peer_card(self, key, info):
        card = ctk.CTkFrame(self.peer_frame, fg_color=CLR["card"], corner_radius=10,
                            border_width=1, border_color=CLR["border"])
        card.pack(fill="x", pady=4, padx=4)

        icon = "🌐" if self.channel == "lan" else "🔵"
        ctk.CTkLabel(card, text=f"{icon}  {info['name']}",
                     font=("Segoe UI", 13, "bold"), text_color=CLR["text"]).pack(anchor="w", padx=12, pady=(8, 0))
        ctk.CTkLabel(card, text=key, font=("Segoe UI", 10),
                     text_color=CLR["muted"]).pack(anchor="w", padx=12, pady=(0, 6))

        card.bind("<Button-1>", lambda e, k=key, i=info: self._select_peer(k, i))
        for child in card.winfo_children():
            child.bind("<Button-1>", lambda e, k=key, i=info: self._select_peer(k, i))
        card.configure(cursor="hand2")
        info["_card"] = card

    def _select_peer(self, key, info):
        # Reset tutti
        for k, v in self.peers.get(self.channel, {}).items():
            if "_card" in v:
                v["_card"].configure(border_color=CLR["border"])
        # Evidenzia
        if "_card" in info:
            info["_card"].configure(border_color=CLR["accent"])
        self.selected_peer = (key, info)
        self.hdr_lbl.configure(text=f"Invio a:  {info['name']}")
        self._update_send_btn()

    def _update_send_btn(self):
        ok = self.selected_peer is not None and bool(self.selected_files) and not self._transfer_active
        self.send_btn.configure(state="normal" if ok else "disabled")

    # ── Discovery callbacks ───────────────────────────────────────────────────
    def _on_peer_found(self, peer_info):
        ip = peer_info["ip"]
        if "lan" not in self.peers:
            self.peers["lan"] = {}
        self.peers["lan"][ip] = peer_info
        self.after(0, self._refresh_peers_ui)

    def _scan_bt(self):
        self._log("🔵 Scansione Bluetooth in corso (5 sec)…")
        def _do():
            devs = BluetoothTransfer.scan_devices()
            if "bt" not in self.peers:
                self.peers["bt"] = {}
            for addr, name in devs:
                self.peers["bt"][addr] = {"name": name, "ip": addr}
            self.after(0, self._refresh_peers_ui)
            self._log(f"🔵 Trovati {len(devs)} dispositivi BT")
        threading.Thread(target=_do, daemon=True).start()

    def _show_bt_info(self):
        win = ctk.CTkToplevel(self)
        win.title("Bluetooth non disponibile")
        win.geometry("480x280")
        win.configure(fg_color=CLR["panel"])
        ctk.CTkLabel(win, text="⚠️  Libreria Bleak mancante",
                     font=("Segoe UI", 16, "bold"), text_color=CLR["warn"]).pack(pady=(24, 8))
        msg = ("Il supporto Bluetooth tramite Bleak non è stato trovato.\n\n"
               "Per abilitarlo apri il terminale e scrivi:\n"
               "pip install bleak\n\n"
               "Riavvia SwiftDrop una volta completata l'installazione.")
        ctk.CTkLabel(win, text=msg, font=("Segoe UI", 12),
                     text_color=CLR["text"], justify="left").pack(padx=30)
        ctk.CTkButton(win, text="OK", command=win.destroy,
                      fg_color=CLR["accent2"]).pack(pady=16)

    # ── File select & send ────────────────────────────────────────────────────
    def _browse_files(self):
        files = filedialog.askopenfilenames(title="Seleziona file da inviare")
        if files:
            self.selected_files = list(files)
            names = "\n".join(os.path.basename(f) for f in files[:3])
            if len(files) > 3:
                names += f"\n… e altri {len(files)-3}"
            self.file_list_lbl.configure(text=names)
            self.drop_lbl.configure(text=f"{len(files)} file selezionat{'o' if len(files)==1 else 'i'}")
            self.drop_icon.configure(text="📄" if len(files) == 1 else "📦")
            self._update_send_btn()

    def _send_files(self):
        if not self.selected_peer or not self.selected_files:
            return
        key, info = self.selected_peer
        self._transfer_active = True
        self._update_send_btn()
        self._prog_start = time.time()
        self._prog_last  = 0

        def _send_next(idx=0):
            if idx >= len(self.selected_files):
                self._transfer_active = False
                self.after(0, self._update_send_btn)
                return
            fp = self.selected_files[idx]
            self._log(f"⚡ Invio '{os.path.basename(fp)}' → {info['name']}")
            if self.channel == "lan":
                TransferClient.send(
                    key, fp,
                    self._on_progress,
                    lambda *a: (self._on_transfer_complete(*a), _send_next(idx+1)),
                    lambda e: (self._on_error(e), _send_next(idx+1))
                )
            else:
                BluetoothTransfer.send_file(
                    key, fp,
                    self._on_progress,
                    lambda *a: (self._on_transfer_complete(*a), _send_next(idx+1)),
                    lambda e: (self._on_error(e), _send_next(idx+1))
                )
        _send_next()

    # ── Transfer callbacks ────────────────────────────────────────────────────
    def _on_progress(self, done, total, filename, direction):
        now = time.time()
        elapsed = now - self._prog_start if hasattr(self, "_prog_start") else 1
        speed = done / elapsed if elapsed > 0 else 0
        pct = done / total if total else 0

        def _upd():
            self.prog_bar.set(pct)
            self.prog_pct.configure(text=f"{int(pct*100)}%")
            self.prog_file_lbl.configure(text=filename[:40])
            sp_str = f"{speed/1_048_576:.1f} MB/s" if speed > 1_048_576 else f"{speed/1024:.0f} KB/s"
            arrow  = "↑" if "tx" in direction else "↓"
            self.prog_speed.configure(text=f"{arrow} {sp_str}  •  {self._fmt_size(done)} / {self._fmt_size(total)}")
        self.after(0, _upd)

    def _on_transfer_complete(self, path, addr, direction):
        name = os.path.basename(path) if os.path.exists(path) else path
        arrow = "✅ Inviato" if "tx" in direction else "📥 Ricevuto"
        self._log(f"{arrow}: {name}")
        self.after(0, lambda: self.prog_bar.set(1))
        self.after(0, lambda: self.prog_pct.configure(text="100%"))

    def _on_error(self, msg):
        self._log(f"❌ Errore: {msg}")
        self._transfer_active = False
        self.after(0, self._update_send_btn)

    def _on_incoming_request(self, ip, filename, size) -> bool:
        result = [False]
        ev = threading.Event()
        def _ask():
            ans = messagebox.askyesno(
                "File in arrivo",
                f"Vuoi ricevere:\n\n{filename}\n({self._fmt_size(size)})\n\nda {ip}?",
                parent=self
            )
            result[0] = ans
            ev.set()
        self.after(0, _ask)
        ev.wait(timeout=30)
        if result[0]:
            self._prog_start = time.time()
        return result[0]

    # ── Helpers ───────────────────────────────────────────────────────────────
    def _log(self, msg: str):
        ts = time.strftime("%H:%M:%S")
        def _do():
            self.log_box.configure(state="normal")
            self.log_box.insert("end", f"[{ts}] {msg}\n")
            self.log_box.see("end")
            self.log_box.configure(state="disabled")
        self.after(0, _do)

    @staticmethod
    def _fmt_size(b: int) -> str:
        if b >= 1_073_741_824: return f"{b/1_073_741_824:.1f} GB"
        if b >= 1_048_576:     return f"{b/1_048_576:.1f} MB"
        if b >= 1024:          return f"{b/1024:.0f} KB"
        return f"{b} B"

    def _change_save_dir(self):
        d = filedialog.askdirectory(title="Cartella di salvataggio")
        if d:
            self.save_dir = d
            self.server.save_dir = d
            self._log(f"📁 Cartella: {d}")

    def _start_services(self):
        self.discovery.start()
        self.server.start()
        if self.bt_available:
            BluetoothTransfer.start_server(
                self.save_dir, self._on_progress,
                self._on_transfer_complete, self._on_incoming_request
            )
        self._log(f"✅ SwiftDrop avviato — {self.device_name}")
        self._log(f"📡 In ascolto su porta {TRANSFER_PORT}")
        if self.bt_available:
            self._log("🔵 Bluetooth (Bleak) disponibile")
        else:
            self._log("🔵 Bluetooth non disponibile (installa bleak)")

    def _on_close(self):
        self.discovery.stop()
        self.server.stop()
        self.destroy()


# ══════════════════════════════════════════════════════════════════════════════
#  Entry point
# ══════════════════════════════════════════════════════════════════════════════
if __name__ == "__main__":
    app = SwiftDropApp()
    app.mainloop()