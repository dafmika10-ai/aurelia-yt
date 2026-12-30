"""Service pendamping AURELIA: cari/lirik (ytmusicapi), stream PCM (yt-dlp + ffmpeg).
Butuh: ffmpeg dan Deno di PATH. Audio keluar: s16le 48 kHz stereo."""
import hmac, json, os, re, subprocess, threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

import urllib.request

import yt_dlp
from ytmusicapi import YTMusic

HOST = os.getenv("AURELIA_HOST", "127.0.0.1")
PORT = int(os.getenv("AURELIA_PORT", "8765"))
TOKEN = os.getenv("AURELIA_TOKEN", "")
YT_HOSTS = {"music.youtube.com", "youtube.com", "www.youtube.com", "m.youtube.com", "youtu.be"}
VIDEO_ID = re.compile(r"[A-Za-z0-9_-]{11}")
STREAMS = threading.BoundedSemaphore(4)
ytm = YTMusic()

AI_KEY = os.getenv("ANTHROPIC_API_KEY", "")
AI_MODEL = os.getenv("AURELIA_AI_MODEL", "claude-haiku-5-5")
AI_SLOTS = threading.BoundedSemaphore(2)
CONTROLS = ("Tombol M membuka menu AURELIA. Di tab Luxy: putar <judul>, antre <judul>, pause, lanjut, skip, volume <0-100>. Perintah: /am play <judul>, pause, skip, stop, loop, "
            "seek <detik>, vol <0-100>, hud, stream, ask <pertanyaan>.")
SYSTEM = ("Namamu Luxy, asisten dalam game untuk Minecraft Java 1.21.11 dan mod AURELIA Music. " + CONTROLS +
          " Jawab dalam bahasa penanya, maksimal 120 kata, teks biasa tanpa markdown. "
          "Bantu gameplay: perintah, cara mencari struktur, survival. Sebut jika perintah butuh cheat/OP. "
          "Jika tidak yakin, katakan tidak yakin.")


def ask(question, context):
    if not AI_KEY:
        return "AI belum aktif (set ANTHROPIC_API_KEY di service). " + CONTROLS
    body = {"model": AI_MODEL, "max_tokens": 400, "system": SYSTEM,
            "messages": [{"role": "user", "content": f"[{context}]\n{question}"}]}
    request = urllib.request.Request(
        "https://api.anthropic.com/v1/messages", json.dumps(body).encode(),
        {"x-api-key": AI_KEY, "anthropic-version": "2023-06-01", "content-type": "application/json"})
    with urllib.request.urlopen(request, timeout=30) as response:
        content = json.load(response).get("content", [])
    text = "".join(b.get("text", "") for b in content if b.get("type") == "text").strip()
    return text or "Asisten tidak memberi jawaban."


class ApiError(Exception):
    def __init__(self, status, message):
        super().__init__(message)
        self.status, self.message = status, message


def video_id_from_url(url):
    u = urlparse(url)
    if u.hostname not in YT_HOSTS:
        raise ApiError(400, "Hanya link YouTube / YouTube Music")
    vid = u.path.strip("/") if u.hostname == "youtu.be" else parse_qs(u.query).get("v", [""])[0]
    if not VIDEO_ID.fullmatch(vid):
        raise ApiError(400, "Link harus menunjuk ke satu lagu (bukan playlist/album)")
    return vid


def track(item):
    seconds = item.get("duration_seconds")
    if seconds is None:
        seconds = 0
        for part in str(item.get("length") or item.get("duration") or "0").split(":"):
            seconds = seconds * 60 + int(part or 0)
    artists = ", ".join(a["name"] for a in item.get("artists") or [] if a.get("name"))
    return {"id": item["videoId"], "title": item.get("title") or "?",
            "artist": artists or "?", "duration": int(seconds)}


def search(query, limit):
    query = query.strip()
    if not query or len(query) > 500:
        raise ApiError(400, "Query kosong atau terlalu panjang")
    if re.match(r"(?i)https?://", query):
        vid = video_id_from_url(query)
        items = ytm.get_watch_playlist(videoId=vid, limit=1).get("tracks", [])
        items = [i for i in items if i.get("videoId") == vid]
    else:
        items = ytm.search(query, filter="songs", limit=limit)
    found = [track(i) for i in items if i.get("videoId") and i.get("isAvailable", True)]
    if not found:
        raise ApiError(404, "Lagu tidak tersedia di YouTube Music")
    return found[:limit]


def lyrics(vid):
    browse_id = ytm.get_watch_playlist(videoId=vid, limit=1).get("lyrics")
    data = ytm.get_lyrics(browse_id, timestamps=True) if browse_id else None
    if not data:
        return {"synced": False, "lines": []}
    if data.get("hasTimestamps"):
        return {"synced": True, "lines": [{"ms": l.start_time, "text": l.text} for l in data["lyrics"]]}
    return {"synced": False, "lines": [{"ms": 0, "text": t} for t in data["lyrics"].splitlines()]}


def cover(vid):
    png = subprocess.run(
        ["ffmpeg", "-nostdin", "-loglevel", "error", "-i", f"https://i.ytimg.com/vi/{vid}/hqdefault.jpg",
         "-vf", "crop=270:270,scale=256:256", "-frames:v", "1", "-f", "image2pipe", "-c:v", "png", "pipe:1"],
        capture_output=True, timeout=20).stdout
    if not png:
        raise ApiError(404, "Cover tidak tersedia")
    return png


def open_pcm(vid, start):
    try:
        opts = {"format": "bestaudio/best", "quiet": True, "noplaylist": True, "socket_timeout": 15}
        with yt_dlp.YoutubeDL(opts) as ydl:
            info = ydl.extract_info(f"https://music.youtube.com/watch?v={vid}", download=False)
    except yt_dlp.utils.DownloadError:
        raise ApiError(404, "Lagu tidak bisa diambil (dibatasi/dihapus, atau yt-dlp perlu diperbarui)")
    headers = "".join(f"{k}: {v}\r\n" for k, v in info.get("http_headers", {}).items())
    proc = subprocess.Popen(
        ["ffmpeg", "-nostdin", "-loglevel", "error", "-reconnect", "1", "-reconnect_streamed", "1",
         "-reconnect_delay_max", "5", "-headers", headers, "-ss", str(start), "-i", info["url"],
         "-vn", "-f", "s16le", "-ar", "48000", "-ac", "2", "pipe:1"],
        stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
    first = proc.stdout.read(4096)
    if not first:
        proc.kill()
        proc.wait()
        raise ApiError(502, "Stream audio gagal dibuka")
    return proc, first


class Handler(BaseHTTPRequestHandler):
    timeout = None

    def send_json(self, status, body):
        data = json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_POST(self):
        try:
            sent = self.headers.get("X-Aurelia-Token", "")
            if TOKEN and not hmac.compare_digest(sent.encode(), TOKEN.encode()):
                raise ApiError(401, "Token salah")
            length = int(self.headers.get("Content-Length", "0"))
            if self.path != "/ask" or not 0 < length <= 16384:
                raise ApiError(400, "Permintaan tidak valid")
            body = json.loads(self.rfile.read(length))
            question = str(body.get("question", "")).strip()[:500]
            if not question:
                raise ApiError(400, "Pertanyaan kosong")
            if not AI_SLOTS.acquire(blocking=False):
                raise ApiError(429, "Asisten sedang sibuk")
            try:
                self.send_json(200, {"answer": ask(question, str(body.get("context", ""))[:2500])})
            finally:
                AI_SLOTS.release()
        except ApiError as e:
            self.send_json(e.status, {"error": e.message})
        except (ValueError, AttributeError):
            self.send_json(400, {"error": "JSON tidak valid"})
        except OSError as e:
            self.log_error("AI: %r", e)
            self.send_json(502, {"error": "AI gagal dihubungi"})

    def do_GET(self):
        url = urlparse(self.path)
        args = {k: v[0] for k, v in parse_qs(url.query).items()}
        parts = url.path.strip("/").split("/")
        try:
            sent = self.headers.get("X-Aurelia-Token", "")
            if TOKEN and not hmac.compare_digest(sent.encode(), TOKEN.encode()):
                raise ApiError(401, "Token salah")
            if parts == ["health"]:
                self.send_json(200, {"ok": True, "ai": bool(AI_KEY)})
            elif parts == ["search"]:
                limit = max(1, min(10, int(args.get("limit", 5))))
                self.send_json(200, search(args.get("q", ""), limit))
            elif len(parts) == 2 and parts[0] in ("lyrics", "stream", "cover") and VIDEO_ID.fullmatch(parts[1]):
                if parts[0] == "lyrics":
                    self.send_json(200, lyrics(parts[1]))
                elif parts[0] == "cover":
                    data = cover(parts[1])
                    self.send_response(200)
                    self.send_header("Content-Type", "image/png")
                    self.send_header("Content-Length", str(len(data)))
                    self.end_headers()
                    self.wfile.write(data)
                else:
                    self.stream(parts[1], max(0, int(args.get("from", 0))))
            else:
                raise ApiError(404, "Endpoint tidak ada")
        except ApiError as e:
            self.send_json(e.status, {"error": e.message})
        except ValueError:
            self.send_json(400, {"error": "Parameter tidak valid"})
        except (BrokenPipeError, ConnectionResetError):
            pass
        except Exception as e:
            self.log_error("%r", e)
            self.send_json(502, {"error": "YouTube Music gagal diakses (coba perbarui service)"})

    def stream(self, vid, start):
        if not STREAMS.acquire(blocking=False):
            raise ApiError(429, "Terlalu banyak stream")
        proc = None
        try:
            proc, chunk = open_pcm(vid, start)
            self.send_response(200)
            self.send_header("Content-Type", "audio/L16;rate=48000;channels=2")
            self.end_headers()
            while chunk:
                self.wfile.write(chunk)
                chunk = proc.stdout.read(4096)
        finally:
            if proc:
                proc.kill()
                proc.wait()
            STREAMS.release()


if __name__ == "__main__":
    if HOST not in ("127.0.0.1", "localhost") and len(TOKEN) < 16:
        raise SystemExit("Set AURELIA_TOKEN (min. 16 karakter) sebelum membuka ke jaringan")
    print(f"AURELIA service di {HOST}:{PORT}")
    ThreadingHTTPServer((HOST, PORT), Handler).serve_forever()
