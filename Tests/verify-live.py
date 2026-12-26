"""Run the NativeAOT UI against a disposable, loopback-only legado-web jar."""
import argparse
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


def verify(binary, out):
    auth = request("/api/auth/register", {
        "username": "reader" + secrets.token_hex(3), "password": secrets.token_urlsafe(18)
    })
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
    subprocess.run([binary, "--check-local", str(out / "live")], check=True, timeout=90,
                   env={**os.environ, "AWALEGADO_TEST_KEY": key})
    shelf = request("/openapi/v1/shelf", headers={"X-API-Key": key})
    item = next(b for b in shelf if b["id"] == 1)
    if item["durChapterIndex"] != 0 or not 0 < item["durChapterPos"] < 10000:
        raise RuntimeError("Missing progress after reopening book")
    print("PASS real server re-read", item["durChapterTitle"], item["durChapterPos"])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("jar", type=Path)
    parser.add_argument("binary", type=Path)
    args = parser.parse_args()
    out = ROOT / "artifacts" / "check"
    out.mkdir(parents=True, exist_ok=True)
    # Never register with an existing service.
    with socket.socket() as probe:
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
                verify(args.binary.resolve(), out)
            finally:
                if server.poll() is None:
                    server.terminate()
                    server.wait(timeout=20)


if __name__ == "__main__":
    main()
