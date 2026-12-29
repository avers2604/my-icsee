import contextlib
import io
import json
import os
import unittest
from pathlib import Path
from unittest.mock import Mock, patch

import bridge
import probe

GW = "192.168.10.2"
GW2 = "192.168.10.3"
CAM = "rtsp://192.168.10.20:554/1"
VIEW = "test_" + "A" * 22


def reply(seq, headers="", body=b"", status="200 OK"):
    head = f"RTSP/1.0 {status}\r\nCSeq: {seq}\r\n{headers}Content-Length: {len(body)}\r\n\r\n"
    return head.encode() + body


def sample(codec, second=90_000):
    sdp = f"v=0\r\nm=video 0 RTP/AVP 96\r\na=rtpmap:96 {codec}/90000\r\na=control:trackID=0\r\n"
    msg = reply(1, 'WWW-Authenticate: Basic realm="go2rtc"\r\n', status="401 Unauthorized")
    msg += reply(2, "Content-Type: application/sdp\r\n", sdp.encode())
    msg += reply(3, "Transport: RTP/AVP/TCP;unicast;interleaved=0-1\r\nSession: 1234;timeout=60\r\n")
    msg += reply(4)
    for n, ts in enumerate((0, second)):
        packet = bytes([128, 96, 0, n]) + ts.to_bytes(4, "big") + bytes(8)
        msg += b"$\x00" + len(packet).to_bytes(2, "big") + packet
    return msg


class Wire:
    def __init__(self, data):
        self.data = io.BytesIO(data)
        self.sent = []

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        pass

    def settimeout(self, timeout):
        pass

    def connect(self, target):
        self.target = target

    def recv(self, _):
        return self.data.read(31)

    def sendall(self, req):
        self.sent.append(req)


class BridgeTests(unittest.TestCase):
    def test_only_two_named_private_outputs(self):
        plan = bridge.plan(GW)
        self.assertEqual([url for _, _, url in bridge.endpoints(plan)],
                         [f"rtsp://{GW}:8554/cam1", f"rtsp://{GW}:8554/cam2"])
        self.assertEqual([h for h, _, _ in bridge.endpoints(bridge.plan(GW, GW2))], [GW, GW2])
        with self.assertRaises(ValueError):
            bridge.plan(GW, GW)

    def test_address_policy_before_network(self):
        with patch("probe.socket.socket") as sock:
            for host in ("0.0.0.0", "127.0.0.1", "localhost", "::1", "8.8.8.8", "192.168.1.255", "100.64.1.1"):
                with self.assertRaises(ValueError):
                    bridge.plan(host)
                with self.assertRaises(ValueError):
                    probe.check_video(host, 8554, "", "viewer", VIEW)
            sock.assert_not_called()

    def test_reject_injection_or_gateway_loop(self):
        for value in (CAM + "#backchannel=1", CAM + "\nexec:random", CAM + "/../test",
                      "exec:echo", "rtsp://a:b@192.168.1.4/1", "rtsp://8.8.8.8/1", f"rtsp://{GW}/1"):
            with self.assertRaises(ValueError):
                bridge.upstream(value, "user", "pwd", [GW])

    def test_config_excludes_secrets_and_disables_other_endpoints(self):
        source = bridge.upstream(CAM, "user", "a:@ /?", [GW])
        self.assertIn("a%3A%40%20%2F%3F@", source)
        self.assertTrue(source.endswith("#backchannel=0"))
        config = bridge.config(GW, (1, 2))
        self.assertEqual(config["app"]["modules"], ["rtsp"])
        self.assertEqual(config["api"]["listen"], "")
        self.assertEqual(config["webrtc"]["listen"], "")
        self.assertEqual(config["rtsp"]["listen"], GW + ":8554")
        self.assertNotIn(VIEW, json.dumps(config))
        self.assertNotIn("192.168.10.20", json.dumps(config))
        with patch.dict(os.environ, {"CREDENTIALS_DIRECTORY": "/unused"}):
            env = bridge.child_env(VIEW, {1: source, 2: "other"}, (1,))
        self.assertEqual(env["MYICSEE_SOURCE_1"], source)
        self.assertNotIn("MYICSEE_SOURCE_2", env)
        self.assertNotIn("CREDENTIALS_DIRECTORY", env)

    def test_launch_creates_only_placeholder_files_and_reaps_both_workers(self):
        env = {
            "MYICSEE_URL_1": CAM, "MYICSEE_USER_1": "test1", "MYICSEE_PASS_1": "dummy1",
            "MYICSEE_URL_2": "rtsp://192.168.10.21:554/1", "MYICSEE_USER_2": "test2", "MYICSEE_PASS_2": "dummy2",
        }
        paths = []
        workers = []

        def start(args, **kwargs):
            template = Path(args[2])
            paths.append(template)
            self.assertTrue(template.exists())
            raw = template.read_text(encoding="utf-8")
            self.assertNotIn(VIEW, raw)
            self.assertNotIn("dummy", raw + str(args))
            source = "cam" + str(len(paths))
            placeholder = json.loads(raw)["streams"][source]
            self.assertIn("dummy", kwargs["env"][placeholder[2:-1]])
            self.assertEqual(kwargs["env"]["MYICSEE_VIEW_PASS"], VIEW)
            worker = Mock()
            worker.poll.return_value = None
            workers.append(worker)
            return worker

        with patch.dict(os.environ, env), patch("bridge.shutil.which", return_value="/mock/go2rtc"), \
                patch("bridge.socket.socket"), patch("bridge.subprocess.Popen", side_effect=start), \
                patch("bridge.time.sleep", side_effect=KeyboardInterrupt), contextlib.redirect_stdout(io.StringIO()):
            with self.assertRaises(KeyboardInterrupt):
                bridge.run(bridge.plan(GW, GW2), "go2rtc", VIEW)
        self.assertEqual(len(workers), 2)
        for worker in workers:
            worker.terminate.assert_called_once()
            worker.wait.assert_called_once()
        self.assertFalse(any(path.exists() for path in paths))

    def test_explicit_approval_required(self):
        with patch("sys.argv", ["bridge.py", "check", "--bind", GW]), patch("probe.socket.socket") as sock:
            with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()), self.assertRaises(SystemExit):
                bridge.main()
            sock.assert_not_called()

    def test_two_profiles_with_synthetic_rtsp_sdp_and_interleaved_video(self):
        wires = [Wire(sample("H264")), Wire(sample("H265"))]
        out = io.StringIO()
        with patch("probe.socket.socket", side_effect=wires), contextlib.redirect_stdout(out):
            self.assertEqual(0, bridge.check(bridge.plan(GW, GW2), VIEW))
        self.assertEqual(wires[0].target, (GW, 8554))
        self.assertEqual(wires[1].target, (GW2, 8554))
        for wire in wires:
            self.assertEqual(len(wire.sent), 4)
            self.assertNotIn(b"Authorization:", wire.sent[0])
            self.assertIn(b"Authorization: Basic", wire.sent[1])
            self.assertIn(b"SETUP ", wire.sent[2])
            self.assertIn(b"PLAY ", wire.sent[3])
        self.assertIn("H265", out.getvalue())
        self.assertNotIn(VIEW, out.getvalue())

    def test_abort_if_open_or_access_denied(self):
        for msg in (reply(1), reply(1, 'WWW-Authenticate: Basic realm="go2rtc"\r\n', status="401 Unauthorized")
                    + reply(2, status="403 Forbidden")):
            wire = Wire(msg)
            with patch("probe.socket.socket", return_value=wire) as sock, contextlib.redirect_stdout(io.StringIO()):
                self.assertEqual(1, bridge.check(bridge.plan(GW), VIEW))
                sock.assert_called_once()
            self.assertLessEqual(len(wire.sent), 2)

    def test_no_motion_in_rtp_clock_and_unsupported_codec_are_not_success(self):
        for msg in (sample("H265", second=0), sample("VP9"), sample("H264")[:-5]):
            with patch("probe.socket.socket", return_value=Wire(msg)), self.assertRaises(probe.ProbeError):
                probe.check_video(GW, 8554, f"rtsp://{GW}:8554/cam1", "viewer", VIEW)


if __name__ == "__main__":
    unittest.main()
