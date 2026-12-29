"""Start a disposable Mock backend and MySQL against local Redis and RocketMQ."""

import argparse
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
from contextlib import ExitStack, contextmanager
import http.client
import json
import math
from pathlib import Path
import socket
import statistics
import subprocess
from threading import Barrier
import time
from uuid import uuid4


BACKEND = Path(__file__).resolve().parents[1]


def run(command, **kwargs):
    return subprocess.run(command, text=True, encoding="utf-8", errors="replace", capture_output=True,
                          timeout=60, **kwargs)


@contextmanager
def process(command, cwd, name):
    with (cwd / f"{name}.log").open("wb") as log:
        proc = subprocess.Popen(command, cwd=cwd, stdout=log, stderr=subprocess.STDOUT)
        try:
            yield proc
        finally:
            if proc.poll() is None:
                proc.terminate()
                proc.wait(timeout=15)


def free_port():
    with socket.socket() as listener:
        listener.bind(("127.0.0.1", 0))
        return listener.getsockname()[1]


def redis(port, database, *args):
    def command(stream, *fields):
        encoded = [str(field).encode() for field in fields]
        stream.write(f"*{len(encoded)}\r\n".encode())
        for field in encoded:
            stream.write(f"${len(field)}\r\n".encode() + field + b"\r\n")
        stream.flush()
        line = stream.readline().rstrip(b"\r\n")
        if line.startswith(b"+"):
            return line[1:].decode()
        if line.startswith(b":"):
            return int(line[1:])
        if line.startswith(b"$"):
            return stream.read(int(line[1:]) + 2)[:-2].decode()
        raise RuntimeError(line.decode())

    with socket.create_connection(("127.0.0.1", port), timeout=5) as conn, conn.makefile("rwb") as stream:
        assert command(stream, "SELECT", database) == "OK"
        return command(stream, *args)


def wait_ready(proc, probe, label):
    deadline = time.monotonic() + 45
    while proc.poll() is None and time.monotonic() < deadline:
        try:
            if probe():
                return
        except OSError:
            pass
        time.sleep(0.3)
    raise RuntimeError(f"{label} unavailable, exit code {proc.poll()}; inspect run logs")


def request(port, path, method="GET", payload=None, gate=None):
    body = json.dumps(payload).encode() if payload is not None else None
    conn = http.client.HTTPConnection("127.0.0.1", port, timeout=10)
    if gate is not None:
        gate.wait(timeout=10)
    start = time.perf_counter_ns()
    try:
        conn.request(method, "/api/" + path, body=body, headers={"Content-Type": "application/json"})
        response = conn.getresponse()
        raw = response.read()
        elapsed = (time.perf_counter_ns() - start) / 1e6
        document = json.loads(raw)
        return {"status": response.status, "ms": elapsed, "body": document}
    finally:
        conn.close()


def data(response, status=200):
    assert response["status"] == status and response["body"]["code"] == 0, response
    return response["body"]["data"]


def project(port, marker):
    path = "projects/" + data(request(port, "projects", "POST", {
        "title": marker, "novel_text": "\n".join(f"Shot {i} tells a story about {marker}." for i in range(1, 6)),
        "style_anchor": marker, "character_anchor": "A traveler",
    }), 201)["id"]
    data(request(port, path + "/storyboard/generate", "POST"))
    shots = data(request(port, path))["shots"]
    assert len(shots) == 5, shots
    return path, shots[0]["id"]


def wait_done(port, path, task):
    deadline = time.monotonic() + 30
    while time.monotonic() < deadline:
        progress = data(request(port, f"{path}/progress?taskId={task}"))
        if progress["status"] == "DONE":
            return progress
        assert progress["status"] != "FAILED", progress
        time.sleep(0.1)
    raise RuntimeError(f"Task {task} timed out: {progress}")


def benchmark(port, args, marker, query):
    fixtures = [project(port, f"{marker}-{index}") for index in range(23)]
    submissions = []
    for index, (path, _) in enumerate(fixtures):
        sample = request(port, path + "/video/generate", "POST")
        task = data(sample, 202)["task_id"]
        progress = wait_done(port, path, task)
        submissions.append({**sample, "sample": index + 1, "warmup": index < 3, "project": path,
                            "terminal_status": progress["status"], "completed_steps": progress["completed_steps"]})
    values = sorted(row["ms"] for row in submissions if not row["warmup"])
    result = {"submissions": submissions, "median_ms": statistics.median(values),
              "p95_ms": values[math.ceil(.95 * len(values)) - 1]}

    path, shot_id = project(port, f"{marker}-race")
    project_id = int(path.split("/")[-1])
    lock_key = "dramaai:lock:shot:" + shot_id
    owner = f"benchmark-{marker}:1"
    hold = "if redis.call('EXISTS',KEYS[1])==0 then redis.call('HSET',KEYS[1],ARGV[1],1) return redis.call('PEXPIRE',KEYS[1],45000) end return 0"
    release = "if redis.call('HEXISTS',KEYS[1],ARGV[1])==1 then return redis.call('DEL',KEYS[1]) end return 0"
    assert redis(args.redis_port, args.redis_db, "EVAL", hold, 1, lock_key, owner) == 1
    try:
        gate = Barrier(16)
        with ThreadPoolExecutor(max_workers=16) as workers:
            futures = [workers.submit(request, port, path + "/video/generate", "POST", gate=gate) for _ in range(16)]
            race = [item.result() for item in futures]
        ids = {data(row, 202)["task_id"] for row in race}
        db_rows = query(f"SELECT task_id,status,active_project_id FROM media_generation_task WHERE project_id={project_id}").stdout.strip().splitlines()
        index = query("SHOW INDEX FROM media_generation_task WHERE Key_name='uk_generation_active_project'").stdout.strip()
        duplicate = query("START TRANSACTION; INSERT INTO media_generation_task(task_id,project_id,active_project_id,plan) "
                          f"SELECT '{uuid4()}',project_id,active_project_id,plan FROM media_generation_task WHERE project_id={project_id}; ROLLBACK;",
                          check=False)
        assert len(ids) == 1 and len(db_rows) == 1, (race, db_rows)
        task = ids.pop()
        assert db_rows[0].split("\t")[::2] == [task, str(project_id)], db_rows
        assert index.split("\t")[1:5] == ["0", "uk_generation_active_project", "1", "active_project_id"], index
        assert duplicate.returncode and "1062" in duplicate.stderr and "uk_generation_active_project" in duplicate.stderr
        result["race"] = {"project": path, "http_status_counts": dict(Counter(row["status"] for row in race)),
                          "requests": race, "distinct_ids": 1, "db_rows": db_rows, "index": index,
                          "duplicate_insert_error": duplicate.stderr.strip()}
    finally:
        redis(args.redis_port, args.redis_db, "EVAL", release, 1, lock_key, owner)
    result["race"]["after_release"] = wait_done(port, path, task)
    result["race"]["after_release_db"] = query(
        f"SELECT task_id,status,active_project_id FROM media_generation_task WHERE project_id={project_id}").stdout.strip()
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    parser.add_argument("--mysql-bin", required=True, type=Path)
    parser.add_argument("--java", required=True, type=Path)
    parser.add_argument("--redis-port", type=int, default=6379)
    parser.add_argument("--redis-db", type=int, required=True, help="Dedicated empty Redis DB for the run")
    parser.add_argument("--rocketmq-port", type=int, default=9876)
    args = parser.parse_args()
    assert redis(args.redis_port, args.redis_db, "DBSIZE") == 0, "Choose a dedicated empty Redis database"
    mysql, mysqld, admin = [str(args.mysql_bin.resolve() / f"{name}.exe") for name in ("mysql", "mysqld", "mysqladmin")]
    jar = BACKEND / "target/dramaai-backend-0.1.0-SNAPSHOT.jar"
    assert jar.is_file(), "Build the current backend with mvn package first"
    cwd = args.output.resolve()
    cwd.mkdir(parents=True)
    marker = uuid4().hex[:12]
    port, db_port = free_port(), free_port()
    db_config = ["--no-defaults", f"--datadir={cwd / 'mysql'}", f"--log-error={cwd / 'mysql-error.log'}"]
    run([mysqld, *db_config, "--initialize-insecure"], check=True)
    client = ["--no-defaults", "--protocol=TCP", "--host=127.0.0.1", f"--port={db_port}", "--user=root",
              "--default-character-set=utf8mb4"]

    def query(sql, check=True):
        return run([mysql, *client, "--batch", "--skip-column-names", "benchmark", "--execute=" + sql], check=check)

    with ExitStack() as cleanup:
        database = cleanup.enter_context(process([mysqld, *db_config, f"--port={db_port}",
                                                  "--bind-address=127.0.0.1", "--mysqlx=OFF"], cwd, "mysql"))
        wait_ready(database, lambda: run([admin, *client, "--silent", "ping"]).returncode == 0, "MySQL")
        cleanup.callback(run, [admin, *client, "shutdown"])
        run([mysql, *client, "--execute=CREATE DATABASE benchmark CHARACTER SET utf8mb4"], check=True)
        for filename in ("schema.sql", "migration_stage6.sql", "migration_stage7.sql"):
            sql = (BACKEND / "src/main/resources/db" / filename).read_text(encoding="utf-8")
            run([mysql, *client, "benchmark"], input=sql, check=True)
        backend = cleanup.enter_context(process([str(args.java.resolve()), "-jar", str(jar),
            "--spring.config.location=classpath:/application.yml", "--spring.profiles.active=benchmark-mock",
            "--server.address=127.0.0.1", f"--server.port={port}",
            f"--spring.datasource.url=jdbc:mysql://127.0.0.1:{db_port}/benchmark",
            "--spring.datasource.username=root", "--spring.datasource.password=",
            "--spring.data.redis.host=127.0.0.1", f"--spring.data.redis.port={args.redis_port}",
            f"--spring.data.redis.database={args.redis_db}", "--dramaai.redis.enabled=true",
            "--dramaai.llm.provider=mock", "--dramaai.llm.mock.fault=none", "--dramaai.media.provider=mock",
            "--dramaai.media.mock.fault-mode=none", "--dramaai.async.enabled=true",
            f"--dramaai.async.name-server=127.0.0.1:{args.rocketmq_port}",
            f"--dramaai.async.topic=dramaai-benchmark-{marker}", f"--dramaai.async.consumer-group=dramaai-benchmark-{marker}",
            "--dramaai.llm.openai.base-url=http://127.0.0.1:1/v1", "--dramaai.llm.openai.api-key=",
            "--dramaai.media.siliconflow.base-url=http://127.0.0.1:1/v1", "--dramaai.media.siliconflow.api-key="], cwd, "backend"))
        wait_ready(backend, lambda: data(request(port, "health"))["async_enabled"] == "true", "backend")
        health = data(request(port, "health"))
        assert health["media_provider"] == health["llm_provider"] == "mock" and health["redis_enabled"] == "true", health
        result = benchmark(port, args, marker, query)
        result.update(health=health, mysql_version=query("SELECT VERSION()").stdout.strip(), redis_db=args.redis_db,
                      topic=f"dramaai-benchmark-{marker}", redis_info=redis(args.redis_port, args.redis_db, "INFO", "server"))
        (cwd / "results.json").write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
        print(f"Median {result['median_ms']:.3f} ms; P95 {result['p95_ms']:.3f} ms; race {result['race']['http_status_counts']}")


if __name__ == "__main__":
    main()
