"""Run the NativeAOT UI against a disposable, loopback-only legado-web jar."""
import argparse
from base64 import b64decode, b64encode
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import io
import json
import os
from pathlib import Path
import secrets
import socket
import subprocess
import tempfile
import threading
import time
import wave
import zipfile
from urllib.parse import quote
from urllib.request import Request, build_opener, ProxyHandler

ROOT = Path(__file__).resolve().parents[1]
BASE = "http://127.0.0.1:18955"
HTTP = build_opener(ProxyHandler({}))


def request(path, body=None, headers=None, method=None):
    headers = dict(headers or {})
    if body is not None:
        if isinstance(body, bytes):
            headers["Content-Type"] = "application/octet-stream"
        else:
            headers["Content-Type"] = "application/json"
            body = json.dumps(body).encode()
    with HTTP.open(Request(BASE + path, body, headers, method=method), timeout=10) as response:
        return json.load(response)


class Voices(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_GET(self):
        if any(self.headers.get(k) for k in ("Cookie", "Authorization", "X-API-Key", "X-Client-Id")):
            self.server.leaked = True
            self.send_error(403)
            return
        if self.path.endswith(".png"):
            self.server.images.append(self.path)
            if self.path.startswith("/broken"):
                data = b"not a picture"
            else:
                image = "Paper.png" if self.path in ("/custom.png", "/reply.png") else "awalegado.png"
                data = (ROOT / "assets" / image).read_bytes()
            self.send_response(200)
            self.send_header("Content-Type", "image/png")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)
            return
        self.server.requests.append(self.path)
        if self.path == "/comment.wav":
            # Confirm the second HTTP request actually reaches the server.
            self.send_response(302)
            self.send_header("Location", "/redirected.wav")
            self.send_header("Content-Length", "0")
            self.end_headers()
            return
        if self.path == "/reply.wav" and self.server.requests.count(self.path) % 2:
            self.send_error(503)
            return
        with io.BytesIO() as buffer:
            with wave.open(buffer, "wb") as w:
                w.setparams((1, 2, 16000, 0, "NONE", ""))
                w.writeframes(bytes(2 * 16000 * 2))  # Two seconds of silence.
            data = buffer.getvalue()
        self.send_response(200)
        self.send_header("Content-Type", "audio/wav")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)


def covered_epub():
    stream = io.BytesIO()
    with zipfile.ZipFile(stream, "w") as epub:
        epub.writestr("mimetype", "application/epub+zip")
        epub.writestr("META-INF/container.xml", """<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container" version="1.0">
            <rootfiles><rootfile full-path="book.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""")
        epub.writestr("book.opf", """<package xmlns="http://www.idpf.org/2007/opf" version="3.0">
            <metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>一场春雪</dc:title>
            <meta name="cover" content="cover"/></metadata><manifest>
            <item id="cover" properties="cover-image" href="cover.png" media-type="image/png"/>
            <item id="one" href="one.xhtml" media-type="application/xhtml+xml"/></manifest>
            <spine><itemref idref="one"/></spine></package>""")
        epub.writestr("one.xhtml", '<html xmlns="http://www.w3.org/1999/xhtml"><body><h1>春雪</h1><p>天色渐亮。</p></body></html>')
        epub.writestr("cover.png", (ROOT / "assets/awalegado.png").read_bytes())
    return stream.getvalue()


def verify(binary, out, size, voices, native_audio):
    credentials = dict(username="reader" + secrets.token_hex(3), password=secrets.token_urlsafe(18))
    auth = request("/api/auth/register", credentials)
    bearer = {"Authorization": "Bearer " + auth["token"]}
    # Only this throwaway loopback server and disposable database use our
    # synthetic source. Its image proxy needs to reach the test media host.
    request("/api/admin/settings", {"privateNetworkAllowlist": "127.0.0.1"}, bearer, method="PUT")
    key = request("/api/apikeys", {"name": "AwALegado test"}, bearer)["key"]
    paragraph = "一早醒来，雾从山的另一面慢慢升起来。远处的帆船在水面留下浅浅的线。\n沿着小路走到村口，旧书店正卸下最后一扇木门。\n"
    text = "\n".join(
        f"第{i}章  {title}\n\n" + paragraph * 24
        for i, title in enumerate(["山光", "夜航", "春日"], 1)
    )
    book = request("/api/shelf/local?name=" + quote("湖上的来信.txt"), text.encode(), bearer)
    assert book["totalChapterNum"] == 3
    epub = request("/api/shelf/local?name=" + quote("一场春雪.epub"), covered_epub(), bearer)
    assert epub["coverUrl"].startswith("/api/shelf/2/local/cover")
    # The only remote images and recordings are served from loopback.
    origin = "https://test.invalid"
    media = f"http://127.0.0.1:{voices.server_port}"
    image = "data:image/png;base64," + b64encode((ROOT / "assets/awalegado.png").read_bytes()).decode()
    script = (ROOT / "Tests/review-fixture.js").read_text().replace("__IMAGE__", image)
    source = dict(bookSourceUrl=origin, bookSourceName="本机评论测试", bookSourceType=0,
                  mainJs=script.replace("__VOICE__", media))
    sid = request("/api/sources", {"source": json.dumps(source)}, bearer)["id"]
    info = request("/api/shelf/open", dict(bookUrl=origin+"/book", name="雾中邮路", coverUrl=media+"/unused.png",
                   author="渡口", sourceId=sid, inShelf=True), bearer)
    assert info["id"] == 3 and info["hasReview"]
    # Exercise the authenticated proxy without fetching anything on the Internet.
    gif = "R0lGODlhAQABAIAAAAAAAP///ywAAAAAAQABAAACAUwAOw=="
    proxy = "/api/proxy/image?url=" + quote("data:image/gif;base64," + gif, safe="") + "&bookId=3&avatar=true"
    with HTTP.open(Request(BASE + proxy, headers=bearer), timeout=10) as response:
        assert response.read() == b64decode(gif)
    summary = request("/api/shelf/3/review/0/summary", headers=bearer)
    assert summary["counts"]["2"] == 3 and summary["counts"]["-1"] == 3
    end = request("/api/shelf/3/review/0/detail?para=-2&page=1", headers=bearer)["items"]
    assert len(end) == 32 and end[0].get("imageUrl") == image and not end[0].get("content")
    sequence = request("/api/shelf/open", dict(bookUrl=origin+"/scroll", name="十二座桥", coverUrl=media+"/source.png",
                       author="渡口", sourceId=sid, inShelf=True), bearer)
    assert sequence["id"] == 4 and sequence["totalChapterNum"] == 12
    for book, path, art in [(3, "/book", "/custom.png"), (4, "/scroll", "/broken.png")]:
        result = request(f"/api/shelf/{book}/cover", dict(bookUrl=origin+path, sourceId=sid), bearer)
        assert result["customCoverUrl"] == media+art
    with HTTP.open(BASE + "/openapi/openapi.yaml", timeout=10) as doc:
        spec = doc.read()
        marks = b"/books/{id}/highlights:" in spec
        reviews = b"/books/{id}/review/{index}/detail:" in spec
    env = {**os.environ, "AWALEGADO_TEST_PICTURES": "1", "AWALEGADO_TEST_ANNOTATIONS": "1" if marks else "0",
           "AWALEGADO_TEST_VOICE": "native" if native_audio else "headless",
           "AWALEGADO_TEST_REVIEWS": "1" if reviews else "0"}
    subprocess.run([binary, "--check-local", str(out / "live"), *size], check=True, timeout=90,
                   env={**env, "AWALEGADO_TEST_KEY": key})
    def verify_images(with_reviews):
        assert "/unused.png" not in voices.images and not voices.leaked, voices.images
        for path in ["/custom.png", "/broken.png", "/source.png"] + (["/avatar.png", "/reply.png", "/broken-avatar.png"] if with_reviews else []):
            assert path in voices.images, (path, voices.images)
        # The same avatar appears in paragraph and chapter lists.
        if with_reviews:
            assert voices.images.count("/avatar.png") == 1, voices.images
        voices.images.clear()
    verify_images(reviews)
    if marks:
        assert len(request("/api/shelf/1/bookmarks", headers=bearer)) == 1
        assert request("/api/shelf/1/highlights", headers=bearer)[0]["note"] == "窗前"
    subprocess.run([binary, "--check-account", str(out / "account"), *size], check=True, timeout=90,
                   env={**env, "AWALEGADO_TEST_USER": credentials["username"],
                        "AWALEGADO_TEST_PASSWORD": credentials["password"]})
    verify_images(True)
    print("PASS custom and fallback covers, anonymous and proxied avatars, no forwarded app credentials")
    expected = ["/comment.wav", "/redirected.wav", "/preview.wav", "/reply.wav", "/reply.wav"]
    expected += ["/chapter.wav"] * (3 if native_audio else 5)
    assert not voices.leaked and voices.requests == expected * (2 if reviews else 1), voices.requests
    print("PASS on-demand anonymous voice downloads, 302 to 200, retry and no background prefetch")
    if marks:
        assert not request("/openapi/v1/books/1/bookmarks", headers={"X-API-Key": key})
        assert "晚风" in request("/openapi/v1/books/1/highlights", headers={"X-API-Key": key})[0]["note"]
        print("PASS API Key and account annotation round trip")
    shelf = request("/openapi/v1/shelf", headers={"X-API-Key": key})
    item = next(b for b in shelf if b["id"] == 1)
    if item["durChapterIndex"] != 0 or not 0 < item["durChapterPos"] < 10000:
        raise RuntimeError("Missing progress after reopening book")
    print("PASS real server re-read", item["durChapterTitle"], item["durChapterPos"])
    assert next(b for b in shelf if b["id"] == 4)["durChapterIndex"] == 0


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("jar", type=Path)
    parser.add_argument("binary", type=Path)
    parser.add_argument("--size", type=int, nargs=2, metavar=("WIDTH", "HEIGHT"), default=())
    parser.add_argument("--native-audio", action="store_true", help="play the silent WAV on the platform backend")
    args = parser.parse_args()
    if any(n < 320 for n in args.size):
        parser.error("The minimum desktop viewport is 320 × 320.")
    out = ROOT / "artifacts" / "check"
    if args.size:
        out = out / f"{args.size[0]}x{args.size[1]}"
    out.mkdir(parents=True, exist_ok=True)
    # Never register with an existing service.
    with socket.socket() as probe:
        probe.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        probe.bind(("127.0.0.1", 18955))
    with tempfile.TemporaryDirectory(dir=out) as db:
        env = {k: v for k, v in os.environ.items() if not k.startswith("LEGADO_")}
        env.update(HOST="127.0.0.1", PORT="18955", LEGADO_DB_TYPE="sqlite", LEGADO_DATA_DIR=db)
        with (out / "server.log").open("w") as log:
            server = subprocess.Popen(["java", "-jar", str(args.jar.resolve())],
                                      cwd=db, env=env, stdout=log, stderr=subprocess.STDOUT)
            try:
                for _ in range(150):
                    if server.poll() is not None:
                        raise RuntimeError("Server stopped. See artifacts/check/server.log")
                    try:
                        config = request("/api/auth/config")
                    except OSError:
                        time.sleep(.2)
                        continue
                    if config["hasUsers"]:
                        raise RuntimeError("Expected a fresh, empty server")
                    break
                else:
                    raise TimeoutError("Server startup timeout")
                with ThreadingHTTPServer(("127.0.0.1", 0), Voices) as voices:
                    voices.requests = []
                    voices.images = []
                    voices.leaked = False
                    thread = threading.Thread(target=voices.serve_forever, daemon=True)
                    thread.start()
                    try:
                        verify(args.binary.resolve(), out, [str(n) for n in args.size], voices, args.native_audio)
                    finally:
                        voices.shutdown()
                        thread.join()
            finally:
                if server.poll() is None:
                    server.terminate()
                    server.wait(timeout=20)


if __name__ == "__main__":
    main()
