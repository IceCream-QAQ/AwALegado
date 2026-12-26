"""Run the NativeAOT UI against a disposable, loopback-only legado-web jar."""
import argparse
import json
import os
from pathlib import Path
import secrets
import shutil
import socket
import subprocess
import tempfile
import time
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


def verify(binary, out, check_challenge, web_dir, credentials):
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
    source = dict(bookSourceUrl=origin, bookSourceName="本机评论测试", bookSourceType=0,
                  mainJs=(ROOT / "Tests/review-fixture.js").read_text())
    sid = request("/api/sources", {"source": json.dumps(source)}, bearer)["id"]
    info = request("/api/shelf/open", dict(bookUrl=origin+"/book", name="雾中邮路",
                   author="渡口", sourceId=sid, inShelf=True), bearer)
    assert info["id"] == 3 and info["hasReview"]
    summary = request("/api/shelf/3/review/0/summary", headers=bearer)
    assert summary["counts"]["2"] == 3 and summary["counts"]["-1"] == 3
    subprocess.run([binary, "--check-local", str(out / "live")], check=True, timeout=90,
                   env={**os.environ, "AWALEGADO_TEST_KEY": key})
    subprocess.run([binary, "--check-account", str(out / "account")], check=True, timeout=90,
                   env={**os.environ, "AWALEGADO_TEST_USER": credentials["username"],
                        "AWALEGADO_TEST_PASSWORD": credentials["password"]})
    shelf = request("/openapi/v1/shelf", headers={"X-API-Key": key})
    item = next(b for b in shelf if b["id"] == 1)
    if item["durChapterIndex"] != 0 or not 0 < item["durChapterPos"] < 10000:
        raise RuntimeError("Missing progress after reopening book")
    print("PASS real server re-read", item["durChapterTitle"], item["durChapterPos"])
    if web_dir:
        # Exercise the original Vue form against an isolated Ktor account.
        # Only this temporary loopback site sees the disposable credentials.
        with HTTP.open(BASE + "/login", timeout=10) as login:
            assert b"local-login-fixture" in login.read(), "Test server did not serve the supplied frontend"
        before = (out / "server.log").read_text()
        subprocess.run([binary, "--check-website"], check=True, timeout=25)
        log = (out / "server.log").read_text()[len(before):]
        for route in ("POST - /api/auth/login", "GET - /api/auth/me", "GET - /api/shelf"):
            assert "200 OK: " + route in log, route
    if check_challenge:
        # Isolated DB only. A deliberately non-routable Cap origin lets the
        # test check presentation and cancellation, not verification itself.
        request("/api/admin/settings", {
            "captchaEnabled": "true", "capEndpoint": "https://captcha.invalid",
            "capSiteKey": "demo", "capSecret": secrets.token_urlsafe(24)
        }, bearer, method="PUT")
        assert request("/api/auth/config")["captcha"]["provider"] == "cap"
        before = (out / "server.log").read_text().count("POST - /api/auth/login")
        subprocess.run([binary, "--check-challenge"], check=True, timeout=35)
        assert (out / "server.log").read_text().count("POST - /api/auth/login") == before


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("jar", type=Path)
    parser.add_argument("binary", type=Path)
    parser.add_argument("--check-challenge", action="store_true", help="also open and cancel a real macOS WebView")
    parser.add_argument("--web-dist", type=Path, help="built local legado-web web/dist for a private WebKit sign-in test")
    args = parser.parse_args()
    out = ROOT / "artifacts" / "check"
    out.mkdir(parents=True, exist_ok=True)
    credentials = dict(username="reader" + secrets.token_hex(3), password=secrets.token_urlsafe(18))
    # Never register with an existing service.
    with socket.socket() as probe:
        probe.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        probe.bind(("127.0.0.1", 18955))
    with tempfile.TemporaryDirectory(dir=out) as db:
        env = {k: v for k, v in os.environ.items() if not k.startswith("LEGADO_")}
        env.update(HOST="127.0.0.1", PORT="18955", LEGADO_DB_TYPE="sqlite", LEGADO_DATA_DIR=db)
        web_dir = None
        if args.web_dist:
            web_dir = Path(db) / "web"
            shutil.copytree(args.web_dist, web_dir)
            page = web_dir / "index.html"
            original = page.read_text()
            script = (ROOT / "Tests/website-fixture.js").read_text()
            script = script.replace("TEST_USERNAME", json.dumps(credentials["username"]))
            script = script.replace("TEST_PASSWORD", json.dumps(credentials["password"]))
            page.write_text(original.replace("</body>", '<script id="local-login-fixture">' + script + "</script></body>"))
            env["LEGADO_WEB_DIR"] = str(web_dir)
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
                verify(args.binary.resolve(), out, args.check_challenge, web_dir, credentials)
            finally:
                if server.poll() is None:
                    server.terminate()
                    server.wait(timeout=20)


if __name__ == "__main__":
    main()
