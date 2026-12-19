import base64
import difflib
import json
import mimetypes
import re
from http.server import BaseHTTPRequestHandler
from pathlib import Path
from urllib.parse import parse_qs, urlparse

from ytmusicapi import YTMusic


def track_payload(item, default_album="YouTube Music", default_artwork=""):
    video_id = item["videoId"]
    url = f"https://www.youtube.com/watch?v={video_id}"
    encoded = base64.urlsafe_b64encode(url.encode()).decode().rstrip("=")
    names = item.get("artists") or []
    artists = ", ".join(a.get("name", "") for a in names if a.get("name")) if isinstance(names, list) else ""
    artist = artists or item.get("artist") or "Unknown artist"
    album = item.get("album") or default_album
    if isinstance(album, dict):
        album = album.get("name") or default_album
    thumbnails = item.get("thumbnails") or []
    artwork = thumbnails[-1].get("url", "") if thumbnails else default_artwork
    return {"id": f"online:0:{encoded}", "title": item.get("title") or "Unknown title",
            "artist": artist, "album": album, "artwork": artwork}


class handler(BaseHTTPRequestHandler):
    def do_GET(self):
        parsed = urlparse(self.path)
        if parsed.path in ("/api/mix", "/api/mix.py"):
            return self.serve_mix(parsed)
        if parsed.path != "/api/search":
            return self.serve_static(parsed.path)
        args = parse_qs(parsed.query)
        mode = args.get("mode", [""])[0]
        if mode == "ip":
            # Lets a guest's browser compare its network address with the one a stream link is tied to.
            forwarded = self.headers.get("x-forwarded-for") or self.headers.get("x-real-ip") or ""
            return self.reply(200, {"ip": forwarded.split(",")[0].strip()})
        if mode == "album":
            browse_id = args.get("id", [""])[0]
            if not re.fullmatch(r"[A-Za-z0-9_-]{8,100}", browse_id):
                return self.reply(400, {"error": "Invalid album ID"})
            try:
                album = YTMusic().get_album(browse_id)
                covers = album.get("thumbnails") or []
                cover = covers[-1].get("url", "") if covers else ""
                return self.reply(200, {"name": album.get("title") or "Album",
                                        "artwork": cover,
                                        "tracks": [track_payload(item, album.get("title") or "Album", cover) for item in album.get("tracks") or [] if item.get("videoId")][:100]})
            except Exception:
                return self.reply(502, {"error": "Album is temporarily unavailable"})
        query = args.get("q", [""])[0].strip()[:120]
        if len(query) < 2:
            return self.reply(400, {"error": "Search is too short"})
        if mode in ("artists", "albums"):
            try:
                results = YTMusic().search(query, filter=mode, limit=30)
                if mode == "artists":
                    artists = []
                    for item in results:
                        thumbnails = item.get("thumbnails") or []
                        if item.get("browseId"):
                            artists.append({"id": item["browseId"], "name": item.get("artist") or item.get("title") or "Artist",
                                            "artwork": thumbnails[-1].get("url", "") if thumbnails else ""})
                    return self.reply(200, {"artists": artists})
                albums = []
                for item in results:
                    thumbnails = item.get("thumbnails") or []
                    names = item.get("artists") or []
                    artist_name = ", ".join(a.get("name", "") for a in names if a.get("name")) if isinstance(names, list) else ""
                    if item.get("browseId"):
                        albums.append({"id": item["browseId"], "title": item.get("title") or "Album",
                                       "artist": artist_name or item.get("artist") or "", "year": str(item.get("year") or ""),
                                       "artwork": thumbnails[-1].get("url", "") if thumbnails else ""})
                return self.reply(200, {"albums": albums})
            except Exception:
                return self.reply(502, {"error": "Catalog is temporarily unavailable"})
        if mode == "artist":
            try:
                client = YTMusic()
                candidates = client.search(query, filter="artists", limit=8)
                candidate = next((item for item in candidates if normalized(item.get("artist") or item.get("title")) == normalized(query) and item.get("browseId")), None)
                if candidate is None:
                    candidate = next((item for item in candidates if item.get("browseId")), None)
                if candidate is None:
                    return self.reply(200, {"name": query, "tracks": [], "albums": []})
                artist = client.get_artist(candidate["browseId"])
                albums = []
                for kind in ("albums", "singles"):
                    section = artist.get(kind) or {}
                    releases = section.get("results") or []
                    if section.get("browseId") and section.get("params"):
                        try:
                            releases = client.get_artist_albums(section["browseId"], section["params"], limit=40)
                        except Exception:
                            pass
                    for item in releases:
                        if item.get("browseId"):
                            thumbnails = item.get("thumbnails") or []
                            albums.append({"id": item["browseId"], "title": item.get("title") or "Untitled", "year": str(item.get("year") or ""),
                                           "artwork": thumbnails[-1].get("url", "") if thumbnails else ""})
                unique = {item["id"]: item for item in albums}
                songs = [track_payload(item, artist.get("name") or query) for item in (artist.get("songs") or {}).get("results") or [] if item.get("videoId")]
                return self.reply(200, {"name": artist.get("name") or query, "tracks": songs[:25], "albums": list(unique.values())[:80]})
            except Exception:
                return self.reply(502, {"error": "Artist is temporarily unavailable"})
        try:
            client = YTMusic()
            # Songs-only search sometimes returns obscure exact-title matches while
            # omitting the known artist entirely. A popular official video gives us
            # an artist hint; search for its audio recording before falling back.
            videos = client.search(query, filter="videos", limit=18)
            anchor = best_anchor(query, videos)
            results = []
            if anchor:
                artists = [a.get("name", "") for a in anchor.get("artists", []) if a.get("name")]
                feature = re.search(r"\b(?:feat|ft)\.?\s+([^)]+)", anchor.get("title", ""), re.I)
                hint = artists[-1] if len(artists) > 1 else feature.group(1) if feature else artists[0] if artists else ""
                if hint:
                    focused = client.search(f"{query} {hint}", filter="songs", limit=25)
                    artist_names = {normalized(name) for name in artists}
                    results.extend(item for item in focused if any(normalized(a.get("name")) in artist_names for a in item.get("artists", [])))
                results.append(dict(anchor, anchored=True))
            else:
                # No official video exists (Drake's "One Dance" has only lyric uploads). A popular upload titled
                # "Artist - Song" still names the artist, so search for that artist's own recording.
                named = titled_artist(query, videos)
                if named:
                    focused = client.search(f"{query} {named}", filter="songs", limit=25)
                    results.extend(item for item in focused if any(normalized(a.get("name")) == normalized(named) for a in item.get("artists", [])))
            results.extend(item for item in client.search(query, limit=25) if item.get("resultType") in ("song", "video"))
            results.extend(client.search(query, filter="songs", limit=35))
            if not results or max((search_score(query, item) for item in results), default=0) < 0.58:
                suggestions = client.get_search_suggestions(query)
                if suggestions:
                    results.extend(client.search(str(suggestions[0]), filter="songs", limit=25))
            unique = {}
            for item in results:
                video_id = item.get("videoId")
                if video_id and video_id not in unique:
                    unique[video_id] = item
            results = sorted(unique.values(), key=lambda item: search_score(query, item), reverse=True)
            tracks = []
            for item in results:
                video_id = item.get("videoId")
                if not video_id:
                    continue
                tracks.append(track_payload(item))
            self.reply(200, {"tracks": tracks})
        except Exception:
            self.reply(502, {"error": "Catalogue search is temporarily unavailable"})

    def serve_mix(self, parsed):
        video_id = parse_qs(parsed.query).get("v", [""])[0]
        if not re.fullmatch(r"[A-Za-z0-9_-]{11}", video_id):
            return self.reply(400, {"error": "Invalid song ID"})
        try:
            radio = YTMusic().get_watch_playlist(videoId=video_id, radio=True, limit=60)
            tracks, seen = [], {video_id}
            for item in radio.get("tracks") or []:
                candidate_id = item.get("videoId")
                title = str(item.get("title") or "").strip()
                length = item.get("length") or ""
                try:
                    duration = 0
                    for part in str(length).split(":"):
                        duration = duration * 60 + int(part)
                except ValueError:
                    duration = 0
                if not candidate_id or candidate_id in seen or not title or "#shorts" in title.lower():
                    continue
                if duration and (duration < 75 or duration > 600):
                    continue
                seen.add(candidate_id)
                artists = ", ".join(a.get("name", "") for a in (item.get("artists") or []) if a.get("name"))
                album = item.get("album") or {}
                thumbnails = item.get("thumbnail") or item.get("thumbnails") or []
                artwork = thumbnails[-1].get("url", "") if thumbnails else ""
                encoded = base64.urlsafe_b64encode(f"https://www.youtube.com/watch?v={candidate_id}".encode()).decode().rstrip("=")
                tracks.append({"id": f"online:0:{encoded}", "title": title,
                               "artist": artists or "Unknown artist", "album": album.get("name", "YouTube Music"),
                               "artwork": artwork})
            return self.reply(200, {"tracks": tracks})
        except Exception:
            return self.reply(502, {"error": "Radio is temporarily unavailable"})

    def do_OPTIONS(self):
        self.send_response(204)
        self.cors()
        self.end_headers()

    def cors(self):
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Access-Control-Allow-Methods", "GET,OPTIONS")
        self.send_header("Access-Control-Allow-Headers", "content-type")

    def serve_static(self, path):
        files = {"/": "index.html", "/index.html": "index.html", "/styles.css": "styles.css", "/queue.css": "queue.css", "/app.js": "app.js", "/config.js": "config.js", "/localmusic-logo.png": "localmusic-logo.png", "/speaker.js": "speaker.js", "/speaker-sync.js": "speaker-sync.js", "/speaker-webaudio.js": "speaker-webaudio.js", "/speaker-test": "speaker-test.html", "/speaker-test.html": "speaker-test.html", "/speaker-test.css": "speaker-test.css", "/speaker-test.js": "speaker-test.js", "/sync-test.wav": "sync-test.wav"}
        name = files.get(path)
        if not name:
            return self.reply(404, {"error": "Not found"})
        target = Path(__file__).resolve().parent.parent / name
        if not target.is_file():
            return self.reply(404, {"error": "Not found"})
        payload = target.read_bytes()
        self.send_response(200)
        self.send_header("Content-Type", mimetypes.guess_type(name)[0] or "application/octet-stream")
        fresh_code = name in ("index.html", "styles.css", "queue.css", "app.js", "speaker.js", "speaker-sync.js", "speaker-webaudio.js", "speaker-test.js", "speaker-test.html")
        self.send_header("Cache-Control", "no-cache, must-revalidate" if fresh_code else "public, max-age=3600")
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)

    def reply(self, status, value):
        payload = json.dumps(value).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Cache-Control", "public, s-maxage=120, stale-while-revalidate=300")
        self.cors()
        self.end_headers()
        self.wfile.write(payload)


def normalized(value):
    text = str(value or "").lower()
    text = re.sub(r"\b(?:i['’]?m a|ima)\b", "im a", text)
    text = re.sub(r"\band\b", " ", text)
    return re.sub(r"[^a-z0-9]+", " ", text).strip()


def squashed(value):
    """Spaces removed, so the query "that power" equals the title "#thatPOWER"."""
    return normalized(value).replace(" ", "")


def same_title(title, wanted):
    return bool(wanted) and (title == wanted or (len(wanted) >= 4 and squashed(title) == squashed(wanted)))


def song_title(value, artists=""):
    text = str(value or "")
    parts = re.split(r"\s[-–—]\s", text, maxsplit=1)
    if len(parts) == 2 and normalized(parts[0]) and normalized(parts[0]) in normalized(artists):
        text = parts[1]
    text = re.sub(r"\s*[\[(](?:feat\.?|ft\.?|official|audio|video|lyrics?).*?[\])]", "", text, flags=re.I)
    text = re.sub(r"\s+(?:feat\.?|ft\.?)\s+.*$", "", text, flags=re.I)
    return normalized(text)


def view_count(value):
    match = re.search(r"([\d.]+)\s*([KMB])?", str(value or ""), re.I)
    if not match:
        return 0
    return float(match.group(1)) * {"K": 1e3, "M": 1e6, "B": 1e9}.get((match.group(2) or "").upper(), 1)


def best_anchor(query, videos):
    wanted = normalized(query)
    exact = [item for item in videos if item.get("videoType") == "MUSIC_VIDEO_TYPE_OMV"
             and same_title(song_title(item.get("title"), " ".join(a.get("name", "") for a in item.get("artists", []))), wanted)]
    return max(exact, key=lambda item: view_count(item.get("views")), default=None)


def titled_artist(query, videos):
    """Artist named in a well-viewed 'Artist - Song' upload whose song matches the query."""
    wanted = normalized(query)
    best, best_views = "", 5e6
    for item in videos:
        parts = re.split(r"\s[-–—]\s", str(item.get("title") or ""), maxsplit=1)
        if len(parts) != 2 or not normalized(parts[0]) or len(parts[0]) > 40:
            continue
        views = view_count(item.get("views"))
        if views > best_views and same_title(song_title(parts[1]), wanted):
            best, best_views = re.sub(r"\s+(?:feat|ft)\.?\s+.*$", "", parts[0], flags=re.I).strip(), views
    return best


def search_score(query, item):
    wanted = normalized(query)
    artists = " ".join(artist.get("name", "") for artist in item.get("artists", []))
    title = song_title(item.get("title"), artists)
    candidate = normalized(f"{title} {artists}")
    if not wanted or not title:
        return 0
    sequence = difflib.SequenceMatcher(None, wanted, title).ratio()
    wanted_tokens, candidate_tokens = set(wanted.split()), set(candidate.split())
    overlap = len(wanted_tokens & candidate_tokens) / max(1, len(wanted_tokens))
    exact = same_title(title, wanted)
    if exact:
        overlap = 1
    title_match = 1.3 if exact else 0.45 if title.startswith(wanted + " ") else 0
    artist_match = 0.4 if normalized(artists) and normalized(artists) in wanted else 0
    popularity = min(0.18, len(str(int(view_count(item.get("views"))))) * 0.025) if item.get("views") else 0
    top = 0.25 if item.get("category") == "Top result" else 0
    # The official video that located the artist is the best answer we have; never rank it below look-alikes.
    video = 0.1 if item.get("anchored") else -0.18 if item.get("videoType") == "MUSIC_VIDEO_TYPE_OMV" else 0
    return sequence * 0.45 + overlap * 0.55 + title_match + artist_match + popularity + top + video
