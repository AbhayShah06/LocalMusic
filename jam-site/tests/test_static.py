import importlib.util
import io
import sys
import types
import unittest
from pathlib import Path

sys.modules.setdefault("ytmusicapi", types.SimpleNamespace(YTMusic=object))
spec = importlib.util.spec_from_file_location("jam_search", Path(__file__).parents[1] / "api" / "search.py")
search = importlib.util.module_from_spec(spec)
spec.loader.exec_module(search)


class StaticAssetsTest(unittest.TestCase):
    def test_speaker_assets_are_served_by_production_handler(self):
        for path in ("/speaker.js", "/speaker-sync.js", "/speaker-webaudio.js", "/speaker-test", "/speaker-test.css", "/speaker-test.js", "/sync-test.wav"):
            with self.subTest(path=path):
                handler = search.handler.__new__(search.handler)
                handler.wfile = io.BytesIO()
                statuses = []
                handler.send_response = statuses.append
                handler.send_header = lambda *_: None
                handler.end_headers = lambda: None
                handler.serve_static(path)
                self.assertEqual(statuses, [200])
                self.assertGreater(len(handler.wfile.getvalue()), 0)


if __name__ == "__main__":
    unittest.main()
