import unittest
from eye import ROUTE, Stream, geometry, ram_cache


class EyeTests(unittest.TestCase):
    def test_ram_cache_required(self):
        self.assertTrue(ram_cache("tmpfs /tmp tmpfs rw,size=2097152k,noswap 0 0"))
        self.assertFalse(ram_cache("tmpfs /tmp tmpfs rw 0 0"))
        self.assertFalse(ram_cache("tmpfs /dev/shm tmpfs rw,noswap 0 0"))
        self.assertFalse(ram_cache("/dev/sda /tmp ext4 rw,noswap 0 0"))

    def test_dedicated_mount_and_loopback(self):
        from eye import Handler
        from unittest.mock import Mock
        mount = "tmpfs /run/vr tmpfs rw,noswap 0 0"
        self.assertTrue(ram_cache(mount, "/run/vr"))
        self.assertFalse(ram_cache(mount, "/tmp"))
        request = Mock(client_address=("127.0.0.1", 4567), path="/healthz")
        Handler.do_GET(request)
        request.reply.assert_called_once_with("text/plain", b"ok")
        request.path = "/eye/1/left/av1/index.m3u8"
        Handler.do_GET(request)
        request.send_error.assert_called_once_with(403)

    def test_packed_geometry(self):
        for side, origin in [("left", "0"), ("right", "iw/2")]:
            self.assertIn(f"cx={origin}:cy=0:w=1920:h=1920:", geometry(8192, 4096, side))
        self.assertIn("w=1920:h=2160:", geometry(3840, 2160, "left"))
        self.assertIn("w=1080:h=1080:", geometry(2160, 1080, "left"))

    def test_routes(self):
        for codec in ("h264", "hevc", "av1"):
            self.assertTrue(ROUTE.fullmatch(f"/eye/42/right/{codec}/index.m3u8"))
        for bad in ("../key", "0.m4s?src=a", "file.mp4", "1.m4s/../../key"):
            self.assertIsNone(ROUTE.fullmatch("/eye/42/left/hevc/" + bad))

    def test_playlist(self):
        s = Stream.__new__(Stream)
        s.step, s.count, s.duration = 2.002, 3, 5
        manifest = s.playlist().decode()
        self.assertIn("#EXTINF:0.996000,\n2.m4s", manifest)
        self.assertEqual(3, manifest.count("#EXTINF:"))
        self.assertTrue(manifest.endswith("#EXT-X-ENDLIST\n"))

    def test_cache_range(self):
        from pathlib import Path
        from tempfile import TemporaryDirectory
        s = Stream.__new__(Stream)
        s.step, s.duration, s.wanted = 2.002, 13.5, 5
        with TemporaryDirectory() as root:
            s.root = Path(root)
            for name in ("1.m4s", "4.m4s", "5.m4s.tmp", "6.m4s"):
                (s.root / name).touch()
            self.assertIsNone(s.cache_range())
            (s.root / "5.m4s").touch()
            self.assertEqual(s.cache_range(), {"startMs": 8008, "endMs": 13500})
            (s.root / "6.m4s").unlink()
            self.assertEqual(s.cache_range(), {"startMs": 8008, "endMs": 12012})

    def test_poll_cannot_change_active_stream(self):
        from unittest.mock import Mock, patch
        from eye import Handler
        stream = Mock(key=("42", "left", "av1"))
        stream.cache_range.return_value = {"startMs": 0, "endMs": 240000}
        handler = Mock(client_address=("192.0.2.1", 1234), headers={"X-VR-Key": "test"})
        with patch("eye.current", stream), patch("eye.KEY", "test", create=True):
            handler.path = "/eye/42/left/av1/cache.json"
            Handler.do_GET(handler)
            handler.reply.assert_called_with("application/json", b'{"startMs": 0, "endMs": 240000}')
            handler.path = "/eye/42/right/av1/cache.json"
            Handler.do_GET(handler)
            handler.reply.assert_called_with("application/json", b"null")
            handler.headers = {}
            Handler.do_GET(handler)
            handler.send_error.assert_called_once_with(403)
            stream.fetch.assert_not_called()
            stream.stop.assert_not_called()

    def test_seek_window(self):
        import json
        import signal
        from unittest.mock import Mock, patch

        probe = {"streams": [{"width": 8192, "height": 4096, "avg_frame_rate": "60000/1001"}],
                 "format": {"duration": "1800"}}
        with patch("eye.subprocess.check_output", return_value=json.dumps(probe)):
            s = Stream(("42", "left", "av1"))
        self.addCleanup(s.stop)
        self.assertGreaterEqual((s.ahead - 8) * s.step, 300)
        self.assertGreaterEqual((s.behind - 3) * s.step, 420)
        s.proc = Mock()
        s.proc.poll.return_value = None
        s.wanted = 250
        first = s.wanted - s.behind
        last = s.wanted + s.ahead
        for i in range(first - 1, last + 1):
            (s.root / f"{i}.m4s").write_bytes(str(i).encode())
        s.fetch("250.m4s")
        self.assertFalse((s.root / f"{first - 1}.m4s").exists())
        s.proc.send_signal.assert_called_once_with(signal.SIGSTOP)
        with patch.object(s, "launch", side_effect=AssertionError("unexpected restart")):
            self.assertEqual(s.fetch(f"{first}.m4s")[1], str(first).encode())
            self.assertEqual(s.fetch(f"{last}.m4s")[1], str(last).encode())
        s.proc.send_signal.assert_called_with(signal.SIGCONT)

    def test_cold_seek_restarts_at_target(self):
        from unittest.mock import patch
        with patch("eye.subprocess.check_output", return_value=(
            '{"streams":[{"width":3840,"height":1920,"avg_frame_rate":"60"}],'
            '"format":{"duration":"1800"}}'
        )):
            s = Stream(("42", "left", "av1"))
        self.addCleanup(s.stop)
        with patch.object(s, "launch", side_effect=TimeoutError) as launch:
            with self.assertRaises(TimeoutError):
                s.fetch("500.m4s")
            launch.assert_called_once_with(500)
