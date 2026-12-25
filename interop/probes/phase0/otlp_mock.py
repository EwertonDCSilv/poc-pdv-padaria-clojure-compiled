"""Receptor OTLP HTTP local para a sonda do exportador Java."""
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
import sys


output = Path(sys.argv[1])


class Receptor(BaseHTTPRequestHandler):
    def do_POST(self):
        if self.path != "/v1/traces":
            self.send_error(404)
            return
        if self.headers.get_content_type() != "application/x-protobuf":
            self.send_error(415)
            return
        size = int(self.headers.get("Content-Length", "0"))
        if not 0 < size <= 65536:
            self.send_error(400)
            return
        data = self.rfile.read(size)
        with (output / "traces.pb").open("ab") as file:
            file.write(data)
        self.send_response(200)
        self.send_header("Content-Type", "application/x-protobuf")
        self.send_header("Content-Length", "0")
        self.end_headers()


with HTTPServer(("127.0.0.1", 0), Receptor) as server:
    (output / "otel.port").write_text(str(server.server_port))
    server.serve_forever()
