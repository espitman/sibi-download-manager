"""Generate local test torrents and serve the payload. Run in an empty scratch directory."""
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import libtorrent as lt
from pathlib import Path
import random
import re

payload = random.Random(54).randbytes(512 * 1024 + 73)
Path("media.mp4").write_bytes(payload)
server = ThreadingHTTPServer(("127.0.0.1", 0), BaseHTTPRequestHandler)
for name, flags in [("v2", lt.create_torrent.v2_only), ("hybrid", 0),
                    ("webseed", lt.create_torrent.v1_only), ("webtorrent", lt.create_torrent.v1_only),
                    ("private", lt.create_torrent.v1_only)]:
    files = lt.file_storage()
    files.add_file("media.mp4", len(payload))
    torrent = lt.create_torrent(files, 32768, flags)
    port = server.server_port
    if name == "webtorrent":
        torrent.add_tracker(f"ws://127.0.0.1:{port}/announce")
    elif name == "private":
        torrent.set_priv(True)
        torrent.add_tracker(f"http://127.0.0.1:{port}/announce")
    else:
        torrent.add_url_seed(f"http://127.0.0.1:{port}/media.mp4")
    lt.set_piece_hashes(torrent, ".")
    Path(name + ".torrent").write_bytes(lt.bencode(torrent.generate()))

class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path.startswith("/announce"):
            if self.headers.get("Upgrade"):
                self.send_error(501)
                return
            body = lt.bencode({"interval": 120, "peers": b""})
            self.send_response(200)
        elif self.path in ("/media.mp4", "/media.mp4/media.mp4"):
            ranges = re.fullmatch(r"bytes=(\d+)-(\d*)", self.headers.get("Range", ""))
            start, end = (int(ranges[1]), int(ranges[2] or len(payload)-1)) if ranges else (0, len(payload)-1)
            body = payload[start:end+1]
            self.send_response(206 if ranges else 200)
            self.send_header("Accept-Ranges", "bytes")
            if ranges:
                self.send_header("Content-Range", f"bytes {start}-{end}/{len(payload)}")
        else:
            return self.send_error(404)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

server.RequestHandlerClass = Handler
server.serve_forever()
