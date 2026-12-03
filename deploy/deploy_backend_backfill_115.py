#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
仅后端：把本地 netsight-server.jar 部署到 115 测试环境并重启、健康检查。
沿用 /opt/nams-server/start.sh（加载 nams.env，profile=staging），不动前端与 SQL。

安全约定：
  - 仅操作 115.159.194.149（测试环境）；
  - 上传 .new -> 备份旧 jar -> 停旧进程 -> 替换 -> start.sh -> 健康检查；
  - 健康检查最多等待 120s。
"""
from __future__ import annotations

import gzip
import hashlib
import os
import posixpath
import shlex
import shutil
import time
from datetime import datetime
from pathlib import Path

import paramiko

HOST = os.environ.get("NAMS_SSH_HOST", "115.159.194.149")
PORT = int(os.environ.get("NAMS_SSH_PORT", "22"))
USER = os.environ.get("NAMS_SSH_USER", "root")
PASSWORD = os.environ.get("NAMS_SSH_PASSWORD") or os.environ.get("SSH_PASSWORD")

REMOTE_DIR = "/opt/nams-server"
REMOTE_JAR = REMOTE_DIR + "/netsight-server.jar"
REMOTE_START = REMOTE_DIR + "/start.sh"
LOCAL_JAR = Path(__file__).resolve().parent.parent / "netsight-server" / "target" / "netsight-server.jar"
LOCAL_GZ = LOCAL_JAR.with_suffix(".jar.gz")
UPLOAD_RETRIES = 3


def md5_file(path: Path) -> str:
    h = hashlib.md5()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def log(msg: str) -> None:
    print(f"[{datetime.now().strftime('%H:%M:%S')}] {msg}", flush=True)


def main() -> None:
    if not PASSWORD:
        raise SystemExit("缺少 NAMS_SSH_PASSWORD / SSH_PASSWORD 环境变量")
    if not LOCAL_JAR.is_file():
        raise SystemExit(f"本地 jar 不存在: {LOCAL_JAR}")

    stamp = datetime.now().strftime("%Y%m%d-%H%M%S")
    size = LOCAL_JAR.stat().st_size
    local_jar_md5 = md5_file(LOCAL_JAR)
    # 确保本地 gz 存在
    if not LOCAL_GZ.is_file():
        with open(LOCAL_JAR, "rb") as fin, gzip.open(LOCAL_GZ, "wb") as fout:
            shutil.copyfileobj(fin, fout)
    local_gz_md5 = md5_file(LOCAL_GZ)
    log(f"本地 jar: {LOCAL_JAR} ({size / 1024 / 1024:.1f} MB) md5={local_jar_md5}")
    log(f"本地 gz: {LOCAL_GZ.name} ({LOCAL_GZ.stat().st_size / 1024 / 1024:.1f} MB) md5={local_gz_md5}")

    REMOTE_GZ = "/tmp/netsight-server.jar.gz.new"

    c = paramiko.SSHClient()
    c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
    c.connect(HOST, PORT, USER, PASSWORD, timeout=20, banner_timeout=30, auth_timeout=30)
    sftp = c.open_sftp()

    def run(cmd: str, check: bool = True, timeout: int = 300) -> tuple[int, str, str]:
        i, o, e = c.exec_command(cmd, timeout=timeout)
        out = o.read().decode("utf-8", "replace")
        err = e.read().decode("utf-8", "replace")
        code = o.channel.recv_exit_status()
        if out.strip():
            log(out.strip()[-3000:])
        if err.strip():
            log("stderr: " + err.strip()[-3000:])
        if check and code != 0:
            raise RuntimeError(f"远程命令失败({code}): {cmd}")
        return code, out, err

    try:
        run("hostname; date '+%F %T'; test -f " + REMOTE_START)

        # 1. 重试上传 gz，远端 md5 校验后解包为 .new，再校验 jar md5
        last_err: Exception | None = None
        for attempt in range(1, UPLOAD_RETRIES + 1):
            try:
                run(f"rm -f {shlex.quote(REMOTE_GZ)}", check=False)
                log(f"上传 gz（第 {attempt}/{UPLOAD_RETRIES} 次）...")
                sftp.put(str(LOCAL_GZ), REMOTE_GZ, confirm=True)
                _, out, _ = run(f"md5sum {shlex.quote(REMOTE_GZ)} | awk '{{print $1}}'")
                remote_gz_md5 = out.strip().splitlines()[-1].strip()
                if remote_gz_md5 != local_gz_md5:
                    raise RuntimeError(f"gz md5 不一致: {local_gz_md5} != {remote_gz_md5}")
                log("gz 上传与 md5 校验通过")
                break
            except Exception as e:  # noqa: BLE001
                last_err = e
                log(f"上传失败: {e}")
                try:
                    sftp.close()
                except Exception:
                    pass
                sftp = c.open_sftp()
                time.sleep(3)
        else:
            raise RuntimeError(f"gz 上传 {UPLOAD_RETRIES} 次均失败: {last_err}")

        run(
            "set -e; "
            f"gunzip -c {shlex.quote(REMOTE_GZ)} > {shlex.quote(REMOTE_JAR + '.new')}; "
            f"rm -f {shlex.quote(REMOTE_GZ)}",
            timeout=300,
        )
        _, out, _ = run(f"md5sum {shlex.quote(REMOTE_JAR + '.new')} | awk '{{print $1}}'")
        remote_jar_md5 = out.strip().splitlines()[-1].strip()
        if remote_jar_md5 != local_jar_md5:
            raise RuntimeError(f"jar md5 不一致: {local_jar_md5} != {remote_jar_md5}")
        log("解包后 jar md5 校验通过")

        # 2. 备份旧 jar、停旧进程、替换、启动
        backup = REMOTE_JAR + f".bak-backfill-{stamp}"
        run(
            "set -e; "
            f"cp -p {shlex.quote(REMOTE_JAR)} {shlex.quote(backup)}; "
            f"if [ -f {REMOTE_DIR}/app.pid ]; then "
            f"OLD=$(cat {REMOTE_DIR}/app.pid); kill $OLD 2>/dev/null || true; "
            f"for i in $(seq 1 30); do kill -0 $OLD 2>/dev/null || break; sleep 1; done; "
            f"kill -9 $OLD 2>/dev/null || true; fi; "
            f"mv {REMOTE_JAR}.new {REMOTE_JAR}; chmod 644 {REMOTE_JAR}; "
            f"cd {REMOTE_DIR} && ./start.sh",
            timeout=300,
        )
        log(f"旧 jar 已备份: {posixpath.basename(backup)}")

        # 3. 健康检查
        deadline = time.time() + 120
        ok = False
        while time.time() < deadline:
            code, out, _ = run(
                "curl -s -o /tmp/health.out -w '%{http_code}' http://127.0.0.1:8080/actuator/health || true",
                check=False, timeout=30,
            )
            if out.strip() == "200":
                run("cat /tmp/health.out", check=False)
                log("后端健康检查 200")
                ok = True
                break
            time.sleep(3)

        run(f"echo '--- pid ---'; cat {REMOTE_DIR}/app.pid; "
            f"echo '--- 最近日志 ---'; tail -n 40 {REMOTE_DIR}/app.log", check=False)

        if not ok:
            run(f"tail -n 120 {REMOTE_DIR}/app.log", check=False)
            raise RuntimeError("后端健康检查超时（120s）")

        log("后端部署完成")
    finally:
        sftp.close()
        c.close()


if __name__ == "__main__":
    main()
