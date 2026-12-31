"""Exercise isolated library identities with colliding book IDs on loopback."""
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
from pathlib import Path
import subprocess
import sys
import threading
from urllib.parse import urlsplit


class Shelves(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def respond(self, value, status=200):
        raw = json.dumps(value).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def request_shelf(self):
        parts = urlsplit(self.path).path.split("/")
        name = parts[1]
        if (parts[2:4] != ["openapi", "v1"] or name not in ("east", "west", "offline")
                or self.headers.get("X-API-Key") != "lgd_" + name or self.headers.get("Authorization")):
            self.server.crossed = True
            return self.respond({"error": "Unexpected library"}, 403)
        if name == "offline":
            return self.respond({"error": "本次连接不可用"}, 503)
        title = "东岸" if name == "east" else "西岸"
        book = dict(id=1, name=title, author="渡口", totalChapterNum=1, bookUrl=f"https://example.invalid/{name}")
        route = "/".join(parts[4:])
        if route == "shelf":
            return self.respond([book])
        if route == "books/1":
            return self.respond(dict(book=book, chapters=[dict(index=0, title=title, isVolume=False)]))
        if route == "books/1/content":
            self.server.opened.append(name)
            return self.respond(dict(bookId=1, index=0, title=title, content=(title+"的灯光。")*300))
        if route == "books/1/progress" and self.command == "PUT":
            if self.progress.get("title") != title:
                self.server.crossed = True
                return self.respond({"error": "Wrong book for this shelf"}, 400)
            self.server.saved.append(name)
            return self.respond(dict(ok=True))
        self.respond({"error":"该测试源不支持远端书签"}, 404)

    def do_GET(self):
        self.request_shelf()

    def do_PUT(self):
        data = bytearray()
        if self.headers.get("Transfer-Encoding") == "chunked":
            while True:
                length = int(self.rfile.readline().split(b";", 1)[0].strip(), 16)
                data.extend(self.rfile.read(length))
                self.rfile.read(2)
                if not length:
                    break
        else:
            data.extend(self.rfile.read(int(self.headers["Content-Length"])))
        self.progress = json.loads(data)
        self.request_shelf()


if __name__ == "__main__":
    output = Path(__file__).resolve().parents[1] / "artifacts" / "check" / "libraries"
    output.mkdir(exist_ok=True, parents=True)
    with ThreadingHTTPServer(("127.0.0.1", 0), Shelves) as server:
        server.opened, server.saved, server.crossed = [], [], False
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            subprocess.run([os.path.abspath(sys.argv[1]), "--check-libraries", str(output / "multi"),
                            str(server.server_port)], check=True, timeout=90)
            assert not server.crossed
            assert server.opened == ["east", "west", "east"], server.opened
            assert "east" in server.saved and "west" in server.saved, server.saved
            print("PASS two sources with colliding IDs, source-specific requests and progress")
        finally:
            server.shutdown()
            thread.join()
