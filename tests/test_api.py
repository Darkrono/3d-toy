"""HTTP/API tests using a temporary fake worker, never a fake production generator."""
import io
import os
from pathlib import Path
import struct
import sys
import tempfile
import time
import unittest

from PIL import Image
from fastapi.testclient import TestClient

temp = tempfile.TemporaryDirectory()
os.environ["ANGLEFORGE_TOKEN"] = "test-token-" + "x" * 40
os.environ["ANGLEFORGE_DATA"] = temp.name
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "backend"))
import server

HEADERS = {"Authorization": "Bearer " + os.environ["ANGLEFORGE_TOKEN"]}


class FakeEngine:
    def generate(self, photos, destination, textured, progress):
        assert "front" in photos and len(photos) >= 2
        progress(50, "Test")
        # Minimal glTF binary container for transport testing only.
        payload = b'{"asset":{"version":"2.0"}}'
        payload += b" " * (-len(payload) % 4)
        destination.write_bytes(b"glTF" + struct.pack("<II", 2, 20 + len(payload))
                                + struct.pack("<I", len(payload)) + b"JSON" + payload)


def photo():
    buf = io.BytesIO()
    Image.new("RGB", (40, 40), "red").save(buf, "JPEG")
    return buf.getvalue()


class ApiTests(unittest.TestCase):
    def setUp(self):
        server.engine = FakeEngine()
        self.client = TestClient(server.app)

    def test_authorization(self):
        self.assertEqual(self.client.get("/health").status_code, 401)
        self.assertEqual(self.client.get("/health", headers=HEADERS).status_code, 200)

    def test_front_and_another_required(self):
        r = self.client.post("/jobs", headers=HEADERS,
                             files={"front": ("front.jpg", photo(), "image/jpeg")})
        self.assertEqual(r.status_code, 400)

    def test_invalid_photo(self):
        r = self.client.post("/jobs", headers=HEADERS,
                             files={"front": ("front.jpg", b"bad", "image/jpeg"),
                                    "left": ("left.jpg", photo(), "image/jpeg")})
        self.assertEqual(r.status_code, 400)

    def test_complete_transport_and_delete(self):
        r = self.client.post("/jobs", headers=HEADERS,
                             files={"front": ("front.jpg", photo(), "image/jpeg"),
                                    "left": ("left.jpg", photo(), "image/jpeg")})
        self.assertEqual(r.status_code, 202, r.text)
        job = r.json()["id"]
        for _ in range(50):
            result = self.client.get("/jobs/" + job, headers=HEADERS).json()
            if result["status"] in ("succeeded", "failed"):
                break
            time.sleep(.05)
        self.assertEqual(result["status"], "succeeded", result)
        self.assertFalse((Path(temp.name) / job / "front.png").exists())
        self.assertEqual(self.client.get(f"/jobs/{job}/download").status_code, 401)
        self.assertEqual(self.client.get(f"/jobs/{job}/download", headers=HEADERS).content[:4], b"glTF")
        self.assertEqual(self.client.get(f"/preview/{job}?expires=1&signature=wrong").status_code, 403)
        url = result["viewer_path"].replace("/view/", "/preview/")
        self.assertEqual(self.client.get(url).content[:4], b"glTF")
        self.assertEqual(self.client.delete("/jobs/" + job, headers=HEADERS).status_code, 200)
        self.assertEqual(self.client.get("/jobs/" + job, headers=HEADERS).status_code, 404)


if __name__ == "__main__":
    unittest.main()
