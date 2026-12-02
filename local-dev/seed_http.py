"""Локальный прокси для записи структурированного ответа штатного импорта CLI."""
from contextlib import contextmanager
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
from threading import Thread
import urllib.error
import urllib.request


@contextmanager
def capture_import(base, routes=('/component-config/import',)):
    reports = []
    class Handler(BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass
        def forward(self):
            if self.headers.get('Transfer-Encoding', '').lower() == 'chunked':
                chunks = []
                while True:
                    size = int(self.rfile.readline().split(b';', 1)[0].strip(), 16)
                    if size == 0:
                        while self.rfile.readline().strip():
                            pass
                        break
                    chunks.append(self.rfile.read(size))
                    self.rfile.read(2)
                raw = b''.join(chunks)
            else:
                raw = self.rfile.read(int(self.headers.get('Content-Length', 0)))
            headers = {k: v for k, v in self.headers.items()
                       if k.lower() not in ('host', 'content-length', 'connection', 'accept-encoding', 'transfer-encoding')}
            request = urllib.request.Request(base + self.path, method=self.command,
                                             headers=headers, data=raw if raw else None)
            try:
                response = urllib.request.urlopen(request, timeout=180)
            except urllib.error.HTTPError as error:
                response = error
            with response:
                body = response.read()
                if self.command == 'POST' and any(route in self.path for route in routes):
                    reports.append(dict(status=response.code, body=json.loads(body)))
                self.send_response(response.code)
                for key, value in response.headers.items():
                    if key.lower() not in ('transfer-encoding', 'connection', 'content-length'):
                        self.send_header(key, value)
                self.send_header('Content-Length', str(len(body)))
                self.end_headers()
                self.wfile.write(body)
        do_GET = do_POST = do_PUT = do_DELETE = do_PATCH = forward
    server = ThreadingHTTPServer(('127.0.0.1', 0), Handler)
    thread = Thread(target=server.serve_forever, daemon=True)
    thread.start()
    try:
        yield f'http://127.0.0.1:{server.server_port}', reports
    finally:
        server.shutdown()
        server.server_close()
        thread.join()
