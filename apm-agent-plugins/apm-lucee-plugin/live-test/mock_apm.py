#!/usr/bin/env python3
"""
A minimal APM server for the live tests: accepts what the agent sends, keeps it, and gives it back as JSON.

  POST /intake/v2/events   what the agent sends (ND-JSON, plain or compressed)
  GET  /                   what the agent asks for first
  GET  /echo               returns the request headers, and records them: this is how the tests see the
                           trace context that the instrumented cfhttp / HTTP calls send
  GET  /_events            everything received so far, one object per event
  POST /_reset             forget everything
"""
import gzip
import json
import sys
import threading
import zlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

LOCK = threading.Lock()
EVENTS = []


def decode(body, encoding):
    if encoding == "gzip":
        return gzip.decompress(body)
    if encoding == "deflate":
        return zlib.decompress(body)
    return body


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *args):
        pass

    def _send(self, code, payload=b"", ctype="application/json"):
        if isinstance(payload, (dict, list)):
            payload = json.dumps(payload).encode()
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)

    def _body(self):
        length = int(self.headers.get("Content-Length") or 0)
        if self.headers.get("Transfer-Encoding", "").lower() == "chunked":
            chunks = []
            while True:
                size = int(self.rfile.readline().strip() or b"0", 16)
                if size == 0:
                    self.rfile.readline()
                    break
                chunks.append(self.rfile.read(size))
                self.rfile.readline()
            return b"".join(chunks)
        return self.rfile.read(length) if length else b""

    def do_GET(self):
        if self.path == "/":
            self._send(200, {"version": "8.12.0"})
        elif self.path.startswith("/echo"):
            headers = {k.lower(): v for k, v in self.headers.items()}
            with LOCK:
                EVENTS.append({"echo": {"path": self.path, "headers": headers}})
            self._send(200, {"headers": headers})
        elif self.path == "/_events":
            with LOCK:
                self._send(200, list(EVENTS))
        else:
            self._send(404, {"error": "not found"})

    def do_POST(self):
        body = self._body()
        if self.path == "/_reset":
            with LOCK:
                EVENTS.clear()
            self._send(200, {})
        elif self.path.startswith("/intake/v2/events"):
            try:
                text = decode(body, self.headers.get("Content-Encoding", "")).decode("utf-8")
            except Exception:
                text = body.decode("utf-8", "replace")
            with LOCK:
                for line in text.splitlines():
                    line = line.strip()
                    if line:
                        try:
                            EVENTS.append(json.loads(line))
                        except ValueError:
                            pass
            self._send(202, {})
        else:
            self._send(404, {"error": "not found"})


def main(port):
    ThreadingHTTPServer(("127.0.0.1", port), Handler).serve_forever()


if __name__ == "__main__":
    main(int(sys.argv[1]) if len(sys.argv) > 1 else 8200)
