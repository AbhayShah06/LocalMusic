import importlib.util
import sys
import types
import unittest
from pathlib import Path
from unittest.mock import patch

sys.modules.setdefault("ytmusicapi", types.SimpleNamespace(YTMusic=object))
spec = importlib.util.spec_from_file_location("localmusic_search", Path(__file__).parents[1] / "api" / "search.py")
search = importlib.util.module_from_spec(spec)
spec.loader.exec_module(search)


class SearchRankingTest(unittest.TestCase):
    def test_and_ampersand_and_feature_credit(self):
        self.assertEqual(search.normalized("Shaq and Kobe"), search.normalized("SHAQ & KOBE"))
        self.assertEqual(search.song_title("Rather Be (feat. Jess Glynne)"), "rather be")

    def test_official_top_result_beats_obscure_exact_title(self):
        official = {"title": "Rick Ross, Meek Mill - SHAQ & KOBE (Official Music Video)",
                    "artists": [{"name": "Rick Ross"}, {"name": "Meek Mill"}],
                    "category": "Top result", "resultType": "video",
                    "videoType": "MUSIC_VIDEO_TYPE_OMV", "views": "20M"}
        obscure = {"title": "Shaq and Kobe", "artists": [{"name": "BiggJoe"}], "resultType": "song"}
        self.assertGreater(search.search_score("Shaq and Kobe", official),
                           search.search_score("Shaq and Kobe", obscure))

    def test_popular_official_video_identifies_artist(self):
        obscure = {"title": "Shaq & Kobe", "artists": [{"name": "BiggJoe"}],
                   "videoType": "MUSIC_VIDEO_TYPE_UGC", "views": "10M"}
        official = {"title": "SHAQ & KOBE", "artists": [{"name": "Rick Ross"},
                    {"name": "Meek Mill"}], "videoType": "MUSIC_VIDEO_TYPE_OMV",
                    "views": "43M"}
        self.assertIs(search.best_anchor("Shaq and Kobe", [obscure, official]), official)

    def test_artist_and_album_catalog_use_release_ids(self):
        class FakeMusic:
            def search(self, query, filter, limit):
                if filter == "albums":
                    return [{"title": "Alluvium", "browseId": "MPREalbum123", "artists": [{"name": "C Duncan"}], "thumbnails": [{"url": "https://example.com/cover.jpg"}]}]
                return [{"artist": "C Duncan", "browseId": "UCartist123"}]
            def get_artist(self, browse_id):
                self_test.assertEqual(browse_id, "UCartist123")
                return {"name": "C Duncan", "songs": {"results": [{"videoId": "abcdefghijk", "title": "Song", "artist": "C Duncan"}]},
                        "albums": {"browseId": "UCalbums123", "params": "params", "results": []}}
            def get_artist_albums(self, browse_id, params, limit):
                return [{"browseId": "MPREalbum123", "title": "Album", "year": "2020", "thumbnails": [{"url": "https://example.com/cover.jpg"}]}]
            def get_album(self, browse_id):
                self_test.assertEqual(browse_id, "MPREalbum123")
                return {"title": "Album", "thumbnails": [{"url": "https://example.com/cover.jpg"}],
                        "tracks": [{"videoId": "abcdefghijk", "title": "Song", "artists": [{"name": "C Duncan"}], "thumbnails": None}]}
        self_test = self
        with patch.object(search, "YTMusic", FakeMusic):
            endpoint = search.handler.__new__(search.handler)
            replies = []
            endpoint.reply = lambda status, body: replies.append((status, body))
            endpoint.path = "/api/search?mode=artist&q=C%20Duncan"
            endpoint.do_GET()
            self.assertEqual(replies[-1][0], 200)
            self.assertEqual(replies[-1][1]["albums"][0]["id"], "MPREalbum123")
            self.assertEqual(replies[-1][1]["tracks"][0]["artist"], "C Duncan")
            endpoint.path = "/api/search?mode=album&id=MPREalbum123"
            endpoint.do_GET()
            self.assertEqual(replies[-1][1]["tracks"][0]["album"], "Album")
            self.assertEqual(replies[-1][1]["tracks"][0]["artwork"], "https://example.com/cover.jpg")
            endpoint.path = "/api/search?mode=albums&q=Alluvium"
            endpoint.do_GET()
            self.assertEqual(replies[-1][1]["albums"][0]["artist"], "C Duncan")
            endpoint.path = "/api/search?mode=artists&q=C%20Duncan"
            endpoint.do_GET()
            self.assertEqual(replies[-1][1]["artists"][0]["name"], "C Duncan")


if __name__ == "__main__":
    unittest.main()
