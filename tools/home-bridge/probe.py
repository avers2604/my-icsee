"""Small bounded RTSP client for the two local go2rtc outputs, no discovery and no redirects."""
import base64
import ipaddress
import re
import socket
import time


PRIVATE = tuple(ipaddress.ip_network(n) for n in ("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16"))
PORT = 8554
LOGIN = "viewer"


def private_ip(value):
    try:
        ip = ipaddress.IPv4Address(value)
        if str(ip) == value and any(ip in n for n in PRIVATE) and ip.packed[-1] not in (0, 255):
            return value
    except ValueError:
        pass
    raise ValueError("Нужен частный IPv4-адрес устройства, без имени хоста и номера порта.")


class ProbeError(Exception):
    pass


class Denied(ProbeError):
    pass


def video_track(sdp):
    for section in re.split(rb"(?m)^m=", sdp)[1:]:
        if not section.startswith(b"video "):
            continue
        codec = re.search(rb"(?im)^a=rtpmap:(\d{1,3}) (H264|H265)/90000\s*$", section)
        control = re.search(rb"(?m)^a=control:(trackID=\d{1,2})\s*$", section)
        if codec and control and int(codec[1]) < 128:
            return codec[2].decode("ascii").upper(), int(codec[1]), control[1].decode("ascii")
    raise ProbeError()


class Session:
    def __init__(self, sock):
        self.sock = sock
        self.end = time.monotonic() + 15
        self.buf = bytearray()
        self.cseq = 0

    def recv(self):
        left = self.end - time.monotonic()
        if left <= 0:
            raise ProbeError()
        self.sock.settimeout(min(8.0, left))
        data = self.sock.recv(8192)
        if not data:
            raise ProbeError()
        self.buf.extend(data)

    def read(self, n):
        if not 0 <= n <= 65536:
            raise ProbeError()
        while len(self.buf) < n:
            self.recv()
        part = bytes(self.buf[:n])
        del self.buf[:n]
        return part

    def request(self, method, url, auth="", extra=""):
        self.cseq += 1
        req = f"{method} {url} RTSP/1.0\r\nCSeq: {self.cseq}\r\n{auth}{extra}\r\n"
        self.sock.sendall(req.encode("ascii"))
        while b"\r\n\r\n" not in self.buf:
            if len(self.buf) > 16384:
                raise ProbeError()
            self.recv()
        data = self.read(self.buf.index(b"\r\n\r\n") + 4)
        lines = data[:-4].decode("ascii").split("\r\n")
        status = re.fullmatch(r"RTSP/1\.0 (\d{3})(?: .*)?", lines[0])
        if not status:
            raise ProbeError()
        headers = {}
        for line in lines[1:]:
            name, sep, value = line.partition(":")
            if not sep or name.lower() in headers:
                raise ProbeError()
            headers[name.lower()] = value.strip()
        if headers.get("cseq") != str(self.cseq):
            raise ProbeError()
        code = int(status[1])
        if not auth:
            if code != 401 or headers.get("www-authenticate", "").lower() != 'basic realm="go2rtc"':
                raise Denied()
        elif code in (401, 403):
            raise Denied()
        elif code != 200:
            raise ProbeError()
        return headers, self.read(int(headers.get("content-length", "0")))

    def two_video_timestamps(self, channel, payload):
        first = None
        for _ in range(2048):
            hdr = self.read(4)
            if hdr[0] != 36:
                raise ProbeError()
            data = self.read(int.from_bytes(hdr[2:4], "big"))
            if hdr[1] != channel:
                continue
            if len(data) <= 12 or data[0] >> 6 != 2 or data[1] & 127 != payload:
                raise ProbeError()
            if first is None:
                first = data[4:8]
            elif data[4:8] != first:
                return
        raise ProbeError()


def check_video(host, port, url, login, password):
    private_ip(host)
    if port != PORT or login != LOGIN:
        raise ProbeError()
    if url not in (f"rtsp://{host}:{port}/cam1", f"rtsp://{host}:{port}/cam2"):
        raise ProbeError()
    token = base64.b64encode((login + ":" + password).encode("ascii")).decode("ascii")
    auth = f"Authorization: Basic {token}\r\n"
    accept = "Accept: application/sdp\r\n"
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as sock:
        sock.settimeout(4)
        sock.connect((host, port))
        client = Session(sock)
        client.request("DESCRIBE", url, extra=accept)
        headers, body = client.request("DESCRIBE", url, auth, accept)
        if headers.get("content-type", "").lower() != "application/sdp":
            raise ProbeError()
        codec, payload, control = video_track(body)
        setup = "Transport: RTP/AVP/TCP;unicast;interleaved=0-1\r\n"
        headers, _ = client.request("SETUP", url + "/" + control, auth, setup)
        session = headers.get("session", "").split(";", 1)[0]
        channel = re.search(r"interleaved=(\d{1,3})-\d{1,3}", headers.get("transport", ""))
        if not re.fullmatch(r"[a-zA-Z0-9._-]{1,128}", session) or not channel:
            raise ProbeError()
        client.request("PLAY", url, auth, "Session: " + session + "\r\n")
        client.two_video_timestamps(int(channel[1]), payload)
        # go2rtc releases this consumer when its dedicated interleaved connection closes.
        return codec
