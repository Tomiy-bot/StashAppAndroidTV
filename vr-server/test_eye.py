import unittest
from eye import ROUTE, Stream, geometry


class EyeTests(unittest.TestCase):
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
