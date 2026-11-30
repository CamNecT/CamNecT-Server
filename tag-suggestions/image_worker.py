"""Internal optional-image transport. SP code and OCR weights live in the private image."""
import base64
import binascii
import io
import json
import os
import signal
import sys
import tempfile
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path

MAX_IMAGE_BYTES = 8_000_000
MAX_ENCODED = 4 * ((MAX_IMAGE_BYTES + 2) // 3)
MAX_REQUEST = MAX_ENCODED + 260_000


class InvalidImage(ValueError):
    pass


def image_suggestions(draft, pages_for, classify):
    from PIL import Image, UnidentifiedImageError

    title, body = draft["title"], draft["content"]
    if (draft["boardCode"] not in ("INFO", "QUESTION")
            or not isinstance(title, str) or len(title) > 200
            or not isinstance(body, str) or len(body) > 20_000):
        raise ValueError("Invalid draft")
    encoded = draft["imageBase64"]
    if not isinstance(encoded, str) or not 0 < len(encoded) <= MAX_ENCODED:
        raise InvalidImage()
    try:
        raw = base64.b64decode(encoded, validate=True)
        if len(raw) > MAX_IMAGE_BYTES:
            raise InvalidImage()
        with Image.open(io.BytesIO(raw)) as image:
            if (image.format not in ("JPEG", "PNG", "WEBP") or image.width * image.height > 48_000_000
                    or getattr(image, "n_frames", 1) != 1):
                raise InvalidImage()
            image.verify()
    except (binascii.Error, UnicodeError, UnidentifiedImageError, Image.DecompressionBombError, OSError, SyntaxError) as exc:
        raise InvalidImage() from exc

    # The temporary files and model's in-process text caches live in one disposable request child.
    with tempfile.TemporaryDirectory() as directory:
        tmp = Path(directory)
        poster = tmp / "draft-image"
        poster.write_bytes(raw)
        try:
            _, pages = pages_for(poster, tmp)
        except (OSError, ValueError, Image.DecompressionBombError) as exc:
            raise InvalidImage() from exc
    row = {"id": "draft", "url": "", "title": title, "body": body}
    result = classify(row, pages)
    if result["reader_version"] != "SP-25":
        raise RuntimeError("Unexpected image reader version")
    recognized = [line["text"] for page in pages for line in page]
    answer = []
    for item in result["auto_candidates"]:
        evidence = item.get("evidence")
        verbatim = isinstance(evidence, str) and evidence and (
            evidence in title or evidence in body or any(evidence in line for line in recognized))
        answer.append({"id": int(item["tag_id"]), "evidence": evidence[:160] if verbatim else None})
    return answer


class ImageHandler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_GET(self):
        self.send_response(204 if self.path == "/ready" else 404)
        self.end_headers()

    def do_POST(self):
        if self.path != "/suggest":
            self.send_error(404)
            return
        try:
            try:
                length = int(self.headers.get("Content-Length", "0"))
            except ValueError:
                self.send_error(400)
                return
            if not 0 < length <= MAX_REQUEST:
                self.send_error(413)
                return
            # Keep the outer process deadline active until the response is sent.
            signal.alarm(40)
            try:
                draft = json.loads(self.rfile.read(length))
                if not isinstance(draft, dict):
                    raise ValueError()
                result = image_suggestions(draft, self.server.pages_for, self.server.classify)
            except InvalidImage:
                self.send_error(415)
                return
            except (KeyError, ValueError, TypeError):
                self.send_error(400)
                return
            payload = json.dumps(result, ensure_ascii=False).encode("utf8")
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(payload)))
            self.end_headers()
            self.wfile.write(payload)
        finally:
            signal.alarm(0)


def main():
    sys.path.insert(0, "/opt/sp")
    from poster_reader import pages_for
    from sp23_evidence import classify

    class ImageServer(HTTPServer):
        request_queue_size = 2

        def process_request(self, request, client_address):
            # The parent removes OCR input and cache even if the child times out or is killed.
            with tempfile.TemporaryDirectory() as directory:
                pid = os.fork()
                if pid == 0:
                    try:
                        tempfile.tempdir = directory
                        super().process_request(request, client_address)
                    finally:
                        os._exit(0)
                try:
                    os.waitpid(pid, 0)
                finally:
                    self.close_request(request)

    with ImageServer(("0.0.0.0", 8081), ImageHandler) as server:
        server.pages_for = pages_for
        server.classify = classify
        server.serve_forever()


if __name__ == "__main__":
    main()
