"""Run the NativeAOT UI against a disposable, loopback-only legado-web jar."""
import argparse
from base64 import b64decode, b64encode
import json
import os
from pathlib import Path
import secrets
import socket
import subprocess
import tempfile
import time
from urllib.parse import quote
from urllib.request import Request, build_opener, ProxyHandler

ROOT = Path(__file__).resolve().parents[1]
BASE = "http://127.0.0.1:18955"
HTTP = build_opener(ProxyHandler({}))


def request(path, body=None, headers=None):
    headers = dict(headers or {})
    if body is not None:
        if isinstance(body, bytes):
            headers["Content-Type"] = "application/octet-stream"
        else:
            headers["Content-Type"] = "application/json"
            body = json.dumps(body).encode()
    with HTTP.open(Request(BASE + path, body, headers), timeout=10) as response:
        return json.load(response)


def verify(binary, out, size):
    credentials = dict(username="reader" + secrets.token_hex(3), password=secrets.token_urlsafe(18))
    auth = request("/api/auth/register", credentials)
    bearer = {"Authorization": "Bearer " + auth["token"]}
    key = request("/api/apikeys", {"name": "AwALegado test"}, bearer)["key"]
    paragraph = "一早醒来，雾从山的另一面慢慢升起来。远处的帆船在水面留下浅浅的线。\n沿着小路走到村口，旧书店正卸下最后一扇木门。\n"
    text = "\n".join(
        f"第{i}章  {title}\n\n" + paragraph * 24
        for i, title in enumerate(["山光", "夜航", "春日"], 1)
    )
    for name in ["湖上的来信", "一场春雪"]:
        book = request("/api/shelf/local?name=" + quote(name + ".txt"), text.encode(), bearer)
        if book["totalChapterNum"] != 3:
            raise RuntimeError("Unexpected TXT chapter detection")
    # Import an offline JS source through the server's own book-source API.
    origin = "https://test.invalid"
    image = "data:image/png;base64," + b64encode((ROOT / "assets/awalegado.png").read_bytes()).decode()
    source = dict(bookSourceUrl=origin, bookSourceName="本机评论测试", bookSourceType=0,
                  mainJs=(ROOT / "Tests/review-fixture.js").read_text().replace("__IMAGE__", image))
    sid = request("/api/sources", {"source": json.dumps(source)}, bearer)["id"]
    info = request("/api/shelf/open", dict(bookUrl=origin+"/book", name="雾中邮路",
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
    sequence = request("/api/shelf/open", dict(bookUrl=origin+"/scroll", name="十二座桥",
                       author="渡口", sourceId=sid, inShelf=True), bearer)
    assert sequence["id"] == 4 and sequence["totalChapterNum"] == 12
    with HTTP.open(BASE + "/openapi/openapi.yaml", timeout=10) as doc:
        spec = doc.read()
        marks = b"/books/{id}/highlights:" in spec
    env = {**os.environ, "AWALEGADO_TEST_ANNOTATIONS": "1" if marks else "0"}
    subprocess.run([binary, "--check-local", str(out / "live"), *size], check=True, timeout=90,
                   env={**env, "AWALEGADO_TEST_KEY": key})
    if marks:
        assert len(request("/api/shelf/1/bookmarks", headers=bearer)) == 1
        assert request("/api/shelf/1/highlights", headers=bearer)[0]["note"] == "窗前"
    subprocess.run([binary, "--check-account", str(out / "account"), *size], check=True, timeout=90,
                   env={**env, "AWALEGADO_TEST_USER": credentials["username"],
                        "AWALEGADO_TEST_PASSWORD": credentials["password"]})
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
                verify(args.binary.resolve(), out, [str(n) for n in args.size])
            finally:
                if server.poll() is None:
                    server.terminate()
                    server.wait(timeout=20)


if __name__ == "__main__":
    main()
