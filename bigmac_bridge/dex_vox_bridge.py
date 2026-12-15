#!/usr/bin/env python3
"""Minimal opt-in HTTPS bridge for Dex Vox on Big Mac.

Keeps Dex Vox (127.0.0.1:4298) and Ollama bound strictly to loopback while
allowing paired Android devices on the owner's private Tailscale or WireGuard
network to talk directly to Big Mac without a MacBook relay.

Security guarantees:
- Opt-in only: does not install launchd services, open public ports, or modify
  router/host settings.
- Private-interface binding only: refuses 0.0.0.0 and public routable IPs.
- Host identity pinning: generates a TLS certificate and prints its SHA-256
  SPKI pin for strict client verification.
- Individually revocable device tokens: stores only SHA-256 token hashes in
  ~/.dex_vox_bridge/devices.json (0600). Revoking one device never affects others.
- Route allowlist: forwards ONLY verified Dex Vox Cast Desk Live Talk / Voice
  Shelf / Health API routes to 127.0.0.1:4298. Never exposes Ollama directly.
- No secret, prompt, or transcript logging.
"""

from __future__ import annotations

import argparse
import base64
import hashlib
import hmac
import http.client
import http.server
import ipaddress
import json
import os
import pathlib
import secrets
import shutil
import socketserver
import ssl
import subprocess
import sys
import time
from urllib.parse import urlsplit

STATE_DIR = pathlib.Path.home() / ".dex_vox_bridge"
CERT_FILE = STATE_DIR / "host.crt"
KEY_FILE = STATE_DIR / "host.key"
PIN_FILE = STATE_DIR / "host.spki.sha256"
DEVICES_FILE = STATE_DIR / "devices.json"

ALLOWED_GET_PATHS = frozenset({
    "/api/health",
    "/api/readiness",
    "/api/cast",
})

ALLOWED_POST_PATHS = frozenset({
    "/api/shelf/library",
    "/api/shelf/bind",
    "/api/shelf/tiger-bind",
    "/api/live/models",
    "/api/live/voice-readiness",
    "/api/live/prepare-model",
    "/api/live/start",
    "/api/live/close",
    "/api/live/text",
    "/api/live/utterance",
    "/api/live/poll",
    "/api/live/heard",
    "/api/live/interrupt",
    "/api/live/hold",
    "/api/live/resume",
    "/api/live/transcript-mode",
    "/api/live/diagnostics",
})

MAX_REQUEST_BYTES = 1_048_576  # Covers 15s 16kHz PCM utterance base64 + overhead


def _ensure_state_dir() -> None:
    STATE_DIR.mkdir(mode=0o700, parents=True, exist_ok=True)
    os.chmod(STATE_DIR, 0o700)


def _is_private_bind_ip(address: str) -> bool:
    try:
        ip = ipaddress.ip_address(address)
    except ValueError:
        return False
    if ip.is_unspecified or ip.is_multicast:
        return False
    # Tailscale CGNAT (100.64.0.0/10), RFC1918 private LAN, ULA IPv6, or loopback
    cgnat = ipaddress.ip_network("100.64.0.0/10")
    return ip.is_private or ip.is_loopback or (isinstance(ip, ipaddress.IPv4Address) and ip in cgnat)


def _compute_spki_pin(cert_path: pathlib.Path) -> str:
    openssl = shutil.which("openssl")
    if not openssl:
        raise RuntimeError("openssl is required to compute the host SPKI fingerprint.")
    pubkey_pem = subprocess.check_output(
        [openssl, "x509", "-in", str(cert_path), "-pubkey", "-noout"],
        stderr=subprocess.DEVNULL,
    )
    spki_der = subprocess.check_output(
        [openssl, "pkey", "-pubin", "-outform", "DER"],
        input=pubkey_pem,
        stderr=subprocess.DEVNULL,
    )
    digest = hashlib.sha256(spki_der).digest()
    return "sha256/" + base64.b64encode(digest).decode("ascii")


def _load_devices() -> dict:
    if not DEVICES_FILE.exists():
        return {"devices": []}
    return json.loads(DEVICES_FILE.read_text(encoding="utf-8"))


def _save_devices(data: dict) -> None:
    _ensure_state_dir()
    tmp = DEVICES_FILE.with_suffix(".tmp")
    fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "w", encoding="utf-8") as handle:
        json.dump(data, handle, indent=2)
    os.replace(tmp, DEVICES_FILE)
    os.chmod(DEVICES_FILE, 0o600)


def _hash_token(token: str) -> str:
    return hashlib.sha256(token.encode("utf-8")).hexdigest()


def cmd_init(args: argparse.Namespace) -> None:
    if not _is_private_bind_ip(args.host):
        raise SystemExit(
            f"Refusing non-private host IP '{args.host}'. Use Big Mac's Tailscale/WireGuard or private IP."
        )
    openssl = shutil.which("openssl")
    if not openssl:
        raise SystemExit("openssl was not found on PATH.")
    _ensure_state_dir()
    if CERT_FILE.exists() and not args.force:
        pin = _compute_spki_pin(CERT_FILE)
        print(f"Existing host identity found at {CERT_FILE}")
        print(f"Host SPKI Pin: {pin}")
        return
    san = f"IP:{args.host}"
    subprocess.check_call(
        [
            openssl, "req", "-x509", "-newkey", "ec",
            "-pkeyopt", "ec_paramgen_curve:prime256v1",
            "-keyout", str(KEY_FILE),
            "-out", str(CERT_FILE),
            "-days", "825",
            "-nodes",
            "-subj", "/CN=Dex Vox Big Mac Bridge",
            "-addext", f"subjectAltName={san}",
        ],
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
    )
    os.chmod(KEY_FILE, 0o600)
    os.chmod(CERT_FILE, 0o644)
    pin = _compute_spki_pin(CERT_FILE)
    PIN_FILE.write_text(pin + "\n", encoding="utf-8")
    os.chmod(PIN_FILE, 0o600)
    print("Initialized Big Mac bridge host identity.")
    print(f"Certificate : {CERT_FILE}")
    print(f"Host SPKI Pin: {pin}")


def cmd_pair(args: argparse.Namespace) -> None:
    if not CERT_FILE.exists():
        raise SystemExit("Run 'init --host <BIG_MAC_PRIVATE_IP>' before pairing a device.")
    if not _is_private_bind_ip(args.host):
        raise SystemExit(
            f"Refusing non-private host IP '{args.host}'. Use Big Mac's Tailscale/WireGuard or private IP."
        )
    pin = _compute_spki_pin(CERT_FILE)
    device_id = "dev-" + secrets.token_hex(6)
    token = secrets.token_urlsafe(32)
    store = _load_devices()
    store["devices"].append({
        "device_id": device_id,
        "device_name": args.device,
        "token_hash": _hash_token(token),
        "created_at": int(time.time()),
        "revoked": False,
    })
    _save_devices(store)
    bundle = {
        "host": args.host,
        "port": args.port,
        "fingerprint": pin,
        "device_id": device_id,
        "device_name": args.device,
        "token": token,
    }
    print("Paste this one-time pairing bundle into Dex Vox on Android (token is not saved in plaintext):")
    print(json.dumps(bundle, separators=(",", ":")))


def cmd_list(_args: argparse.Namespace) -> None:
    store = _load_devices()
    devices = store.get("devices", [])
    if not devices:
        print("No paired Android devices.")
        return
    for d in devices:
        status = "REVOKED" if d.get("revoked") else "ACTIVE"
        print(f"{d['device_id']}  {status:<8}  {d['device_name']}")


def cmd_revoke(args: argparse.Namespace) -> None:
    store = _load_devices()
    found = False
    for d in store.get("devices", []):
        if d["device_id"] == args.device_id:
            d["revoked"] = True
            found = True
    if not found:
        raise SystemExit(f"Device ID not found: {args.device_id}")
    _save_devices(store)
    print(f"Revoked device {args.device_id}. Existing tokens for this device are rejected immediately.")


class ThreadingBridgeServer(socketserver.ThreadingMixIn, http.server.HTTPServer):
    daemon_threads = True
    allow_reuse_address = True

    def __init__(self, server_address, handler_cls, upstream_port: int):
        super().__init__(server_address, handler_cls)
        self.upstream_port = upstream_port


class DexVoxBridgeHandler(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, format: str, *args) -> None:
        # Log only timestamp, method, sanitized path, and status code — never tokens or bodies.
        path = urlsplit(self.path).path if hasattr(self, "path") else "-"
        sys.stderr.write(f"[dex-vox-bridge] {self.command} {path}\n")

    def _send_json(self, status: int, payload: dict) -> None:
        body = json.dumps(payload).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def _authenticate(self) -> bool:
        auth = self.headers.get("Authorization", "")
        if not auth.startswith("Bearer "):
            return False
        token = auth[len("Bearer "):].strip()
        if not token:
            return False
        candidate_hash = _hash_token(token)
        store = _load_devices()
        for dev in store.get("devices", []):
            if dev.get("revoked"):
                continue
            stored_hash = dev.get("token_hash", "")
            if stored_hash and hmac.compare_digest(candidate_hash, stored_hash):
                return True
        return False

    def _proxy(self, method: str) -> None:
        if not self._authenticate():
            self._send_json(401, {"error": "Device unpaired or revoked.", "code": "unpaired"})
            return

        path = urlsplit(self.path).path
        allowed = ALLOWED_GET_PATHS if method == "GET" else ALLOWED_POST_PATHS
        if path not in allowed:
            self._send_json(403, {"error": "Route not allowed by Dex Vox bridge.", "code": "route_blocked"})
            return

        body = b""
        if method == "POST":
            try:
                length = int(self.headers.get("Content-Length", "0"))
            except ValueError:
                self._send_json(400, {"error": "Invalid Content-Length."})
                return
            if length < 0 or length > MAX_REQUEST_BYTES:
                self._send_json(413, {"error": "Request payload too large."})
                return
            body = self.rfile.read(length) if length > 0 else b"{}"

        upstream_port = self.server.upstream_port
        upstream_host = f"127.0.0.1:{upstream_port}"
        headers = {
            "Host": upstream_host,
            "Accept": "application/json",
        }
        if method == "POST":
            headers["Content-Type"] = "application/json"
            headers["X-Dex-Vox"] = "desk"
            headers["Content-Length"] = str(len(body))

        conn = http.client.HTTPConnection("127.0.0.1", upstream_port, timeout=95)
        try:
            conn.request(method, path, body=body if method == "POST" else None, headers=headers)
            resp = conn.getresponse()
            resp_bytes = resp.read()
            content_type = resp.getheader("Content-Type", "application/json; charset=utf-8")
            self.send_response(resp.status)
            self.send_header("Content-Type", content_type)
            self.send_header("Content-Length", str(len(resp_bytes)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(resp_bytes)
        except OSError:
            self._send_json(
                503,
                {
                    "error": "Dex Vox local service is not running on Big Mac loopback.",
                    "code": "backend_not_ready",
                },
            )
        finally:
            conn.close()

    def do_GET(self) -> None:
        self._proxy("GET")

    def do_POST(self) -> None:
        self._proxy("POST")


def cmd_serve(args: argparse.Namespace) -> None:
    if not CERT_FILE.exists() or not KEY_FILE.exists():
        raise SystemExit("Run 'init --host <BIG_MAC_PRIVATE_IP>' first.")
    if not _is_private_bind_ip(args.bind):
        raise SystemExit(
            f"Refusing to bind to non-private IP '{args.bind}'. Bind strictly to Big Mac's Tailscale/WireGuard IP."
        )
    pin = _compute_spki_pin(CERT_FILE)
    server = ThreadingBridgeServer((args.bind, args.port), DexVoxBridgeHandler, args.upstream_port)
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.minimum_version = ssl.TLSVersion.TLSv1_2
    ctx.load_cert_chain(certfile=str(CERT_FILE), keyfile=str(KEY_FILE))
    server.socket = ctx.wrap_socket(server.socket, server_side=True)
    print(f"Dex Vox opt-in bridge listening on https://{args.bind}:{args.port}")
    print(f"Forwarding allowlisted Dex Vox routes to http://127.0.0.1:{args.upstream_port}")
    print(f"Host SPKI Pin: {pin}")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\nBridge stopped cleanly.")
    finally:
        server.server_close()


def main() -> None:
    parser = argparse.ArgumentParser(description="Opt-in Dex Vox HTTPS bridge for Big Mac.")
    sub = parser.add_subparsers(dest="cmd", required=True)

    p_init = sub.add_parser("init", help="Generate Big Mac TLS identity and SPKI pin")
    p_init.add_argument("--host", required=True, help="Big Mac private Tailscale/WireGuard IP")
    p_init.add_argument("--force", action="store_true", help="Rotate host TLS key and certificate")
    p_init.set_defaults(func=cmd_init)

    p_pair = sub.add_parser("pair", help="Mint an individually revocable Android device credential")
    p_pair.add_argument("--device", required=True, help="Readable device label, e.g. 'Galaxy S21+'")
    p_pair.add_argument("--host", required=True, help="Big Mac private Tailscale/WireGuard IP")
    p_pair.add_argument("--port", type=int, default=4299, help="Bridge port (default 4299)")
    p_pair.set_defaults(func=cmd_pair)

    p_list = sub.add_parser("list", help="List paired Android devices")
    p_list.set_defaults(func=cmd_list)

    p_revoke = sub.add_parser("revoke", help="Revoke one paired Android device by device_id")
    p_revoke.add_argument("--device-id", required=True, help="Device ID from 'list'")
    p_revoke.set_defaults(func=cmd_revoke)

    p_serve = sub.add_parser("serve", help="Run the opt-in HTTPS bridge in the foreground")
    p_serve.add_argument("--bind", required=True, help="Big Mac private Tailscale/WireGuard IP")
    p_serve.add_argument("--port", type=int, default=4299, help="Bridge HTTPS port (default 4299)")
    p_serve.add_argument("--upstream-port", type=int, default=4298, help="Loopback Dex Vox port (default 4298)")
    p_serve.set_defaults(func=cmd_serve)

    args = parser.parse_args()
    args.func(args)


if __name__ == "__main__":
    main()
