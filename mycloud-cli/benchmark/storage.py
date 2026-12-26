"""Loopback-only versioned byte store for the MyCloud benchmark. No signature validation."""

import base64
import hashlib
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlsplit
from uuid import uuid4


class Store(ThreadingHTTPServer):
    request_queue_size = 128

    def __init__(self):
        super().__init__(("127.0.0.1", 19462), Handler)
        self.versions = {}
        self.latest = {}
        self.lock = threading.Lock()
        self.events = []


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.0"

    def log_message(self, *args):
        pass  # Request targets contain signed query parameters.

    def do_PUT(self):
        url = urlsplit(self.path)
        body = self.rfile.read(int(self.headers["Content-Length"]))
        digest = base64.b64encode(hashlib.sha256(body).digest()).decode()
        supplied = self.headers.get("x-amz-checksum-sha256") or parse_qs(url.query).get("x-amz-checksum-sha256", [None])[0]
        if supplied != digest:
            return self.send_error(400)
        version = str(uuid4())
        with self.server.lock:
            self.server.events.append("PUT")
            self.server.versions[url.path, version] = (body, digest)
            self.server.latest[url.path] = version
        self.send_response(200)
        self.send_header("x-amz-version-id", version)
        self.send_header("x-amz-checksum-sha256", digest)
        self.send_header("Content-Length", "0")
        self.end_headers()

    def do_HEAD(self):
        url = urlsplit(self.path)
        with self.server.lock:
            self.server.events.append(self.command)
            version = parse_qs(url.query).get("versionId", [self.server.latest.get(url.path)])[0]
            item = self.server.versions.get((url.path, version))
        if item is None:
            return self.send_error(404)
        body, checksum = item
        self.send_response(200)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("x-amz-version-id", version)
        self.send_header("x-amz-checksum-sha256", checksum)
        self.end_headers()
        if self.command == "GET":
            self.wfile.write(body)

    do_GET = do_HEAD


if __name__ == "__main__":
    with Store() as store:
        store.serve_forever()
