#!/usr/bin/env python3
"""
A mail trap for the live tests: an SMTP server that keeps what it receives, and refuses one recipient, so that a delivery
can succeed or fail on demand.

  mailtrap.py [smtp_port] [control_port]      (2525 and 2526 by default)

  SMTP                 any message is accepted, except when a recipient contains "refuse": that one gets a 550
  GET  /messages       what was received: sender, recipients and subject of each message
  POST /reset          forget everything
"""
import json
import socketserver
import sys
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

LOCK = threading.Lock()
MESSAGES = []


class Smtp(socketserver.StreamRequestHandler):
    def reply(self, line):
        self.wfile.write((line + "\r\n").encode())
        self.wfile.flush()

    def handle(self):
        sender, rcpts = None, []
        self.reply("220 mailtrap ESMTP")
        while True:
            raw = self.rfile.readline()
            if not raw:
                return
            line = raw.decode("utf-8", "replace").strip()
            cmd = line.upper()
            if cmd.startswith("EHLO"):
                self.wfile.write(b"250-mailtrap\r\n250 8BITMIME\r\n")
                self.wfile.flush()
            elif cmd.startswith("HELO"):
                self.reply("250 mailtrap")
            elif cmd.startswith("MAIL FROM"):
                sender, rcpts = line[10:].strip(), []
                self.reply("250 ok")
            elif cmd.startswith("RCPT TO"):
                rcpt = line[8:].strip()
                if "refuse" in rcpt.lower():
                    self.reply("550 5.1.1 recipient refused by the mail trap")
                else:
                    rcpts.append(rcpt)
                    self.reply("250 ok")
            elif cmd == "DATA":
                if not rcpts:
                    self.reply("554 no valid recipients")
                    continue
                self.reply("354 end with <CRLF>.<CRLF>")
                data = []
                while True:
                    row = self.rfile.readline()
                    if not row or row in (b".\r\n", b".\n"):
                        break
                    data.append(row.decode("utf-8", "replace"))
                subject = next((d.split(":", 1)[1].strip() for d in data if d.lower().startswith("subject:")), "")
                with LOCK:
                    MESSAGES.append({"from": sender, "to": rcpts, "subject": subject})
                self.reply("250 queued")
            elif cmd == "RSET":
                sender, rcpts = None, []
                self.reply("250 ok")
            elif cmd == "NOOP":
                self.reply("250 ok")
            elif cmd == "QUIT":
                self.reply("221 bye")
                return
            else:
                self.reply("502 not implemented")


class Control(BaseHTTPRequestHandler):
    def _send(self, body):
        data = json.dumps(body).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        with LOCK:
            self._send(MESSAGES)

    def do_POST(self):
        with LOCK:
            MESSAGES.clear()
        self._send({"ok": True})

    def log_message(self, *args):
        pass


class Server(socketserver.ThreadingMixIn, socketserver.TCPServer):
    allow_reuse_address = True
    daemon_threads = True


def main():
    smtp_port = int(sys.argv[1]) if len(sys.argv) > 1 else 2525
    control_port = int(sys.argv[2]) if len(sys.argv) > 2 else 2526
    threading.Thread(target=ThreadingHTTPServer(("127.0.0.1", control_port), Control).serve_forever, daemon=True).start()
    Server(("127.0.0.1", smtp_port), Smtp).serve_forever()


if __name__ == "__main__":
    main()
