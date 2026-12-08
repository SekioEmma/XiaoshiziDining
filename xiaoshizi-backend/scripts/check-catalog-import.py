#!/usr/bin/env python3
"""Exercise the packaged CLI and HTTP contract with disposable, synthetic local data."""

import csv
import json
import os
from pathlib import Path
import socket
import subprocess
import tempfile
import time
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen

BACKEND = Path(__file__).resolve().parents[1]
EXAMPLE = BACKEND / "catalog-import" / "synthetic-example"
JAR = BACKEND / "build" / "libs" / "xiaoshizi-backend-0.1.0.jar"
DEMO_ID = "tdw_hcy_f1_w01"
REAL_ID = "real_example_stall_a"


def patch_stalls(path, rows):
    path.mkdir()
    for filename in ("canteens.csv", "floors.csv"):
        header = (EXAMPLE / filename).read_text(encoding="utf-8").splitlines()[0]
        (path / filename).write_text(header + "\n", encoding="utf-8")
    with (path / "stalls.csv").open("w", encoding="utf-8-sig", newline="") as f:
        writer = csv.writer(f)
        writer.writerow(["stall_id", "canteen_id", "floor_id", "window_number", "name"])
        writer.writerows(rows)
    return path


def main(tmp):
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        port = str(sock.getsockname()[1])
    env = dict(os.environ, XSZ_BIND_ADDRESS="127.0.0.1", XSZ_PORT=port, XSZ_CAS_ENABLED="false",
               XSZ_LOCAL_REGISTRATION="true", XSZ_DATABASE_USER="sa", XSZ_DATABASE_PASSWORD="",
               XSZ_DATABASE_URL="jdbc:h2:file:" + str(tmp / "db")
                                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;WRITE_DELAY=0")
    # Prevent external Spring configuration from overriding the disposable DB or loopback server.
    env = {k: v for k, v in env.items() if not k.startswith("SPRING_") and k not in ("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS")}
    java = ["java", "-jar", str(JAR)]
    base = "http://127.0.0.1:" + port + "/api/xiaoshizi/v1"

    def cli(mode, path, expected, code=0):
        result = subprocess.run([*java, "catalog-import", mode, str(path)], cwd=tmp, env=env,
                                capture_output=True, text=True, timeout=60)
        assert result.returncode == code and expected in result.stdout, result.stdout + result.stderr
        print(next(line for line in result.stdout.splitlines() if line.startswith(expected)), flush=True)
        return result.stdout

    def api(path, body=None, token=None, status=200):
        headers = {"Content-Type": "application/json"}
        if token is not None:
            headers["Authorization"] = "Bearer " + token
        data = None if body is None else json.dumps(body).encode()
        req = Request(base + path, data=data, headers=headers)
        try:
            with urlopen(req, timeout=3) as response:
                status_actual, payload = response.status, json.load(response)
        except HTTPError as e:
            status_actual, payload = e.code, json.load(e)
        assert status_actual == status, (path, status_actual, payload)
        if status < 400:
            assert payload["ok"] is True
        return payload.get("data")

    def with_server(demo, check):
        with (tmp / "server.log").open("w+", encoding="utf-8") as log:
            server = subprocess.Popen(java, cwd=tmp, env={**env, "XSZ_DEMO_CATALOG": str(demo).lower()},
                                      stdout=log, stderr=subprocess.STDOUT)
            try:
                for _ in range(130):
                    assert server.poll() is None, "server exited during startup"
                    try:
                        catalog = api("/food/catalog")
                        break
                    except URLError:
                        time.sleep(0.2)
                else:
                    raise RuntimeError("server did not start")
                assert catalog["demo"] is demo
                check(catalog)
            except Exception:
                log.seek(0)
                print(log.read())
                raise
            finally:
                server.terminate()
                try:
                    server.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    server.kill()
                    server.wait()

    def make_review(stall, token, content):
        return api(f"/food/stalls/{stall}/reviews", {"rating": 4, "content": content, "tags": ["合成"]},
                   token=token, status=201)["id"]

    def read_reviews(stall):
        return api(f"/food/stalls/{stall}/reviews")["items"]

    token = None
    demo_review = None
    real_review = None

    def seed_demo(catalog):
        nonlocal token, demo_review
        assert len(catalog["stalls"]) == 210
        token = api("/auth/register", {"username": "synthetic_test", "password": "synthetic-password"},
                    status=201)["accessToken"]
        demo_review = make_review(DEMO_ID, token, "仅用于合成演示评价")
        print("demo: 210 windows; saved a synthetic demo review", flush=True)

    def empty(catalog):
        assert catalog["canteens"] == catalog["stalls"] == []
        assert api("/food/stalls") == {"items": [], "nextCursor": None}
        print("demo off before import: valid empty catalog and page", flush=True)

    def check_real(catalog, renamed=False):
        nonlocal real_review
        assert len(catalog["canteens"]) == 2
        assert {s["id"] for s in catalog["stalls"]} == {
            REAL_ID, "real_example_stall_b", "real_example_stall_c"}
        assert [c["floorCount"] for c in catalog["canteens"]] == [2, 1]
        assert catalog["canteens"][1]["aliases"] == []
        api(f"/food/stalls/{DEMO_ID}/reviews", status=404)
        page = api("/food/stalls?campus=TANGDAOWAN&canteenId=real_example_a&floor=1&q=HCY-1")
        first, = page["items"]
        assert first["id"] == REAL_ID
        if renamed:
            assert first["customName"] == "合成样例改名后的窗口" and first["windowNumber"] == 8
            assert first["indexCode"] == "HCY-1-08"
            assert first["reviewCount"] == 1 and first["averageRating"] == 4
            review, = read_reviews(REAL_ID)
            assert review["id"] == real_review and review["stallId"] == REAL_ID
            print("rename + renumber: same ID and same review; omitted windows retained", flush=True)
        else:
            assert first["customName"] == "合成样例, 粥铺" and first["indexCode"] == "HCY-1-01"
            assert first["reviewCount"] == 0 and read_reviews(REAL_ID) == []
            real_review = make_review(REAL_ID, token, "仅用于合成导入评价")
            print("official HTTP: only the 3 imported windows; no borrowed demo reviews", flush=True)

    cli("--dry-run", EXAMPLE, "DRY-RUN add=8 update=0 unchanged=0 errors=0")
    with_server(True, seed_demo)
    with_server(False, empty)
    cli("--apply", EXAMPLE, "APPLIED add=8 update=0 unchanged=0 errors=0")
    cli("--apply", EXAMPLE, "APPLIED add=0 update=0 unchanged=8 errors=0")
    with_server(False, check_real)

    renamed = patch_stalls(tmp / "renamed", [
        [REAL_ID, "real_example_a", "real_example_a_floor_a", 8, "合成样例改名后的窗口"],
    ])
    cli("--dry-run", renamed, "DRY-RUN add=0 update=1 unchanged=0 errors=0")
    cli("--apply", renamed, "APPLIED add=0 update=1 unchanged=0 errors=0")

    bad = patch_stalls(tmp / "bad", [
        [REAL_ID, "real_example_a", "real_example_a_floor_a", 8, "合成错误批次不得改名"],
        ["real_bad_floor", "real_example_a", "real_missing_floor", 99, "合成不存在楼层"],
        ["real_wrong_parent", "real_example_b", "real_example_a_floor_a", 99, "合成跨食堂楼层"],
        ["real_wrong_parent", "real_example_b", "real_example_b_floor_a", 99, "合成重复 ID"],
    ])
    output = cli("--apply", bad, "REJECTED", code=2)
    assert "稳定 ID 重复" in output and output.count("楼层不存在或不属于该食堂") == 2

    # This batch is syntactically valid and reaches transactional apply-time validation.
    conflict = patch_stalls(tmp / "conflict", [
        [REAL_ID, "real_example_a", "real_example_a_floor_a", 8, "合成冲突批次不得改名"],
        ["real_address_conflict", "real_example_a", "real_example_a_floor_b", 1, "合成重复窗口号"],
    ])
    output = cli("--apply", conflict, "REJECTED add=0 update=1 unchanged=0 errors=1", code=2)
    assert "同一楼层的窗口编号已占用" in output
    with_server(False, lambda catalog: check_real(catalog, renamed=True))

    def verify_demo(catalog):
        assert len(catalog["stalls"]) == 210 and not any(s["id"].startswith("real_") for s in catalog["stalls"])
        assert read_reviews(DEMO_ID)[0]["id"] == demo_review
        api(f"/food/stalls/{REAL_ID}/reviews", status=404)
        print("demo restored: original demo review retained and imported windows hidden", flush=True)

    with_server(True, verify_demo)


if __name__ == "__main__":
    if not JAR.is_file():
        raise SystemExit("Build the backend bootJar first: " + str(JAR))
    with tempfile.TemporaryDirectory(prefix="xiaoshizi-catalog-") as directory:
        main(Path(directory))
