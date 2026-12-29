#!/usr/bin/env python3
"""Two fixed, owner-approved RTSP feeds. Plan is offline; run/check require explicit approval."""
import argparse
import getpass
import json
import os
import re
import shutil
import signal
import socket
import subprocess
import sys
import time
from pathlib import Path
from tempfile import TemporaryDirectory
from urllib.parse import quote, urlsplit

from probe import Denied, LOGIN, PORT, ProbeError, check_video, private_ip

PASS_KEY = "MYICSEE_VIEW_PASS"


def upstream(url, user, password, binds):
    """No executable sources, userinfo, fragments, redirects selected by configuration, or DNS."""
    if len(url) > 512 or not re.fullmatch(r"rtsp://[0-9.]+(?::[0-9]+)?/[a-zA-Z0-9._~/?&=+-]*", url):
        raise ValueError("Нужен адрес RTSP без логина, пароля и параметров go2rtc.")
    parts = urlsplit(url)
    host = private_ip(parts.hostname)
    if host in binds or parts.port == 0 or ".." in parts.path.split("/") or "//" in parts.path:
        raise ValueError("Проверьте адрес камеры. Петли и неоднозначные пути запрещены.")
    if not user or not password or ":" in user or any(
        len(s) > 128 or not s.isprintable() for s in (user, password)
    ):
        raise ValueError("Нужны учётные данные камеры без управляющих символов.")
    return "rtsp://" + quote(user, safe="") + ":" + quote(password, safe="") + "@" + url[7:] + "#backchannel=0"


def config(host, numbers):
    return {
        "app": {"modules": ["rtsp"]},
        "api": {"listen": ""},
        "webrtc": {"listen": ""},
        "rtsp": {"listen": f"{private_ip(host)}:{PORT}", "username": LOGIN,
                 "password": "${" + PASS_KEY + "}"},
        "streams": {f"cam{i}": "${MYICSEE_SOURCE_" + str(i) + "}" for i in numbers},
        "log": {"level": "error"},
    }


def plan(host, second=None):
    private_ip(host)
    if second is None:
        return [(host, (1, 2))]
    if host == private_ip(second):
        raise ValueError("Второй IP должен отличаться от первого.")
    return [(host, (1,)), (second, (2,))]


def endpoints(groups):
    return [(host, i, f"rtsp://{host}:{PORT}/cam{i}") for host, ids in groups for i in ids]


def secret(key, label):
    if key in os.environ:
        return os.environ[key]
    if not sys.stdin.isatty():
        raise ValueError("Для скрытого ввода нужен терминал или заполненные переменные окружения.")
    return getpass.getpass(label + ": ")


def view_password():
    value = secret(PASS_KEY, "Пароль шлюза для viewer (16–96 символов A–Z, a–z, 0–9, _ или -)")
    if not re.fullmatch(r"[a-zA-Z0-9_-]{16,96}", value):
        raise ValueError("Недопустимый формат пароля шлюза.")
    return value


def child_env(password, sources, numbers):
    # No inherited CREDENTIALS_DIRECTORY, debug options or unrelated credentials.
    env = {k: os.environ[k] for k in ("PATH", "SystemRoot", "WINDIR") if k in os.environ}
    env[PASS_KEY] = password
    for i in numbers:
        env[f"MYICSEE_SOURCE_{i}"] = sources[i]
    return env


def run(groups, binary, password):
    with TemporaryDirectory(prefix="myicsee-") as workdir:
        serve(groups, binary, password, Path(workdir))


def serve(groups, binary, password, workdir):
    exe = shutil.which(binary)
    if not exe:
        raise ValueError("Установите go2rtc или укажите --go2rtc с путём к программе.")
    binds = [ip for ip, _ in groups]
    sources = {}
    for _, i, _ in endpoints(groups):
        url = secret(f"MYICSEE_URL_{i}", f"Адрес RTSP камеры {i} без логина и пароля")
        user = secret(f"MYICSEE_USER_{i}", f"Логин камеры {i}")
        pwd = secret(f"MYICSEE_PASS_{i}", f"Пароль камеры {i}")
        if password == pwd:
            raise ValueError("Для шлюза нужен отдельный пароль.")
        sources[i] = upstream(url, user, pwd, binds)
    if sources[1] == sources[2]:
        raise ValueError("Указан один и тот же источник дважды.")
    for host in binds:
        with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as local:
            local.bind((host, PORT))  # Verify local assignment and available port, never listen here.
    workers = []
    try:
        for host, numbers in groups:
            template = workdir / f"bridge-{numbers[0]}.yaml"
            # JSON is a YAML subset. Only environment variable placeholders reach disk or argv.
            template.write_text(json.dumps(config(host, numbers), indent=2), encoding="utf-8")
            args = [exe, "-c", str(template)]
            workers.append(subprocess.Popen(
                args, env=child_env(password, sources, numbers), stdin=subprocess.DEVNULL,
                stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
            ))
        print("Процессы запущены. Проверьте потоки командой check. Остановка по Ctrl+C.", flush=True)
        while all(p.poll() is None for p in workers):
            time.sleep(0.5)
        raise RuntimeError("Процесс шлюза завершился. Проверьте версию go2rtc, адреса и доступность порта.")
    finally:
        for proc in workers:
            if proc.poll() is None:
                proc.terminate()
            try:
                proc.wait(timeout=3)
            except subprocess.TimeoutExpired:
                proc.kill()
                proc.wait()


def check(groups, password):
    ok = True
    for host, i, url in endpoints(groups):
        try:
            codec = check_video(host, PORT, url, LOGIN, password)
            print(f"cam{i} · RTSP с авторизацией, SDP {codec}, получены видеопакеты RTP/TCP")
        except Denied:
            print(f"cam{i} · Защита шлюза не подтверждена или вход отклонён. Проверка остановлена.")
            return 1
        except (ProbeError, OSError, ValueError):
            print(f"cam{i} · Поток не подтверждён. Проверьте маршрут и источник.")
            ok = False
    return 0 if ok else 1


def main():
    parser = argparse.ArgumentParser(description="Два домашних RTSP-потока без публикации в интернете.")
    parser.add_argument("action", choices=["plan", "run", "check"])
    parser.add_argument("--bind", required=True, help="Адрес шлюза в домашней сети")
    parser.add_argument("--second-bind", help="Второй адрес того же шлюза для одновременного просмотра")
    parser.add_argument("--go2rtc", default="go2rtc")
    parser.add_argument("--approve-home", action="store_true", help="Подтверждаю свои устройства и домашнюю сеть")
    args = parser.parse_args()
    groups = plan(args.bind, args.second_bind)
    for _, _, url in endpoints(groups):
        print(url)
    print("Логин шлюза:", LOGIN)
    if args.action == "plan":
        print(json.dumps([config(host, ids) for host, ids in groups], indent=2))
        return 0
    if not args.approve_home:
        parser.error("Нужен флаг --approve-home для подтверждённой домашней сети.")
    password = view_password()
    if args.action == "check":
        return check(groups, password)
    if hasattr(signal, "SIGTERM"):
        signal.signal(signal.SIGTERM, signal.default_int_handler)
    run(groups, args.go2rtc, password)
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except KeyboardInterrupt:
        print("Остановлено.")
    except (OSError, RuntimeError, EOFError, ValueError):
        # Never echo an address, password or response from a failed parser or subprocess.
        print("Ошибка запуска. Проверьте приватные IP, пути, пароли и наличие go2rtc.", file=sys.stderr)
        sys.exit(2)
