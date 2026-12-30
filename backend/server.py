"""Private, single-user API for AngleForge 3D. Start with one uvicorn worker."""
import hashlib
import hmac
import html
import json
import os
import secrets
import shutil
import time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from typing import Optional

from fastapi import Depends, FastAPI, File, Form, Header, HTTPException, UploadFile
from fastapi.responses import FileResponse, HTMLResponse
from fastapi.staticfiles import StaticFiles
from PIL import Image, ImageOps, UnidentifiedImageError
from engine import HunyuanEngine, VIEWS

ROOT = Path(os.environ.get("ANGLEFORGE_DATA", "./jobs")).resolve()
ROOT.mkdir(parents=True, exist_ok=True)
TOKEN = os.environ.get("ANGLEFORGE_TOKEN", "")
if len(TOKEN) < 32:
    raise RuntimeError("Set ANGLEFORGE_TOKEN to a random secret of at least 32 characters.")
MAX_BYTES = 15 * 1024 * 1024
STATIC = Path(__file__).parent / "static"
app = FastAPI(title="AngleForge 3D", docs_url=None, redoc_url=None, openapi_url=None)
app.mount("/static", StaticFiles(directory=STATIC), name="static")
pool = ThreadPoolExecutor(max_workers=1)
engine = None


def auth(authorization: Optional[str] = Header(default=None)):
    if not hmac.compare_digest(authorization or "", "Bearer " + TOKEN):
        raise HTTPException(401, "Invalid access token")


def job_dir(job: str) -> Path:
    if len(job) != 32 or any(c not in "0123456789abcdef" for c in job):
        raise HTTPException(404, "Model not found")
    directory = ROOT / job
    if not (directory / "job.json").is_file():
        raise HTTPException(404, "Model not found")
    return directory


def record(directory, **changes):
    path = directory / "job.json"
    meta = json.loads(path.read_text()) if path.exists() else {}
    meta.update(changes)
    new = directory / "job.tmp"
    new.write_text(json.dumps(meta))
    new.replace(path)


def read(directory):
    return json.loads((directory / "job.json").read_text())


def ticket(job, expires):
    return hmac.new(TOKEN.encode(), f"{job}:{expires}".encode(), hashlib.sha256).hexdigest()


def check_ticket(job, expires, signature):
    if expires < time.time() or not hmac.compare_digest(ticket(job, expires), signature):
        raise HTTPException(403, "Preview link expired. Refresh the model in the app.")


def model_path(directory):
    path = directory / "model.glb"
    if read(directory)["status"] != "succeeded" or not path.is_file():
        raise HTTPException(409, "Model is not ready.")
    return path


def worker(directory, textured):
    global engine
    try:
        record(directory, status="running", progress=3, message="Loading AI model")
        if engine is None:
            engine = HunyuanEngine()
        paths = {v: directory / f"{v}.png" for v in VIEWS if (directory / f"{v}.png").exists()}
        engine.generate(paths, directory / "model.tmp.glb", textured,
                        lambda p, m: record(directory, progress=p, message=m))
        (directory / "model.tmp.glb").replace(directory / "model.glb")
        record(directory, status="succeeded", progress=100, message="Ready", finished=int(time.time()))
    except Exception as exc:
        import traceback
        traceback.print_exc()
        record(directory, status="failed", message="Generation failed. Check GPU server logs.",
               finished=int(time.time()))
    finally:
        for v in VIEWS:
            (directory / f"{v}.png").unlink(missing_ok=True)
        (directory / "model.tmp.glb").unlink(missing_ok=True)


@app.get("/health", dependencies=[Depends(auth)])
def health():
    return {"ok": True, "engine": "Hunyuan3D-2mv", "viewer_available": (STATIC / "model-viewer.min.js").exists()}


async def normalize(upload, destination):
    raw = destination.with_suffix(".upload")
    count = 0
    try:
        with raw.open("wb") as file:
            while block := await upload.read(1024 * 1024):
                count += len(block)
                if count > MAX_BYTES:
                    raise HTTPException(413, "Each photo must be less than 15 MB.")
                file.write(block)
        with Image.open(raw) as im:
            if im.width * im.height > 60_000_000:
                raise HTTPException(413, "Image resolution is too large.")
            im = ImageOps.exif_transpose(im).convert("RGB")
            im.thumbnail((1600, 1600), Image.Resampling.LANCZOS)
            im.save(destination, "PNG")
    except (UnidentifiedImageError, OSError, Image.DecompressionBombError):
        raise HTTPException(400, "One photo could not be decoded.")
    finally:
        raw.unlink(missing_ok=True)
        await upload.close()


@app.post("/jobs", dependencies=[Depends(auth)], status_code=202)
async def create(front: UploadFile = File(...), left: Optional[UploadFile] = File(None),
                 back: Optional[UploadFile] = File(None), right: Optional[UploadFile] = File(None),
                 textured: bool = Form(True)):
    inputs = {"front": front, "left": left, "back": back, "right": right}
    if sum(x is not None for x in inputs.values()) < 2:
        raise HTTPException(400, "A front photo and at least one other angle are required.")
    active = sum(1 for d in ROOT.iterdir() if d.is_dir() and (d/"job.json").is_file()
                 and read(d).get("status") in ("queued", "running"))
    if active >= 2:
        raise HTTPException(429, "Two jobs are already active. Wait and retry.")
    job = secrets.token_hex(16)
    directory = ROOT / job
    directory.mkdir(mode=0o700)
    try:
        for v, upload in inputs.items():
            if upload is not None:
                await normalize(upload, directory / f"{v}.png")
        record(directory, id=job, status="queued", progress=0, message="Queued",
               created=int(time.time()), textured=textured, views=[v for v, u in inputs.items() if u])
        pool.submit(worker, directory, textured)
    except Exception:
        shutil.rmtree(directory, ignore_errors=True)
        raise
    return {"id": job, "status": "queued"}


@app.get("/jobs", dependencies=[Depends(auth)])
def list_jobs():
    items = [read(d) for d in ROOT.iterdir() if d.is_dir() and (d / "job.json").is_file()]
    return {"jobs": sorted(items, key=lambda x: x["created"], reverse=True)}


@app.get("/jobs/{job}", dependencies=[Depends(auth)])
def status(job: str):
    meta = read(job_dir(job))
    if meta["status"] == "succeeded":
        expires = int(time.time()) + 1800
        meta["viewer_path"] = f"/view/{job}?expires={expires}&signature={ticket(job, expires)}"
    return meta


@app.get("/jobs/{job}/download", dependencies=[Depends(auth)])
def download(job: str):
    return FileResponse(model_path(job_dir(job)), media_type="model/gltf-binary",
                        filename=f"angleforge-{job[:8]}.glb", headers={"Cache-Control": "no-store"})


@app.delete("/jobs/{job}", dependencies=[Depends(auth)])
def delete(job: str):
    directory = job_dir(job)
    if read(directory)["status"] in ("queued", "running"):
        raise HTTPException(409, "Cannot delete a running job.")
    shutil.rmtree(directory)
    return {"deleted": True}


@app.get("/view/{job}", response_class=HTMLResponse)
def view(job: str, expires: int, signature: str):
    check_ticket(job, expires, signature)
    model_path(job_dir(job))
    if not (STATIC / "model-viewer.min.js").exists():
        return HTMLResponse("<h2>Install the 3D viewer on the server, then refresh.</h2>", status_code=503)
    source = html.escape(f"/preview/{job}?expires={expires}&signature={signature}", quote=True)
    return HTMLResponse(f"""<!doctype html><html><head><meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="referrer" content="no-referrer"><script type="module" src="/static/model-viewer.min.js"></script>
<style>html,body{{margin:0;height:100%;background:#0c1720;color:#fff;font:15px system-ui}}model-viewer{{height:100%;width:100%;background:radial-gradient(ellipse at 50% 45%,#233a47,#0c1720 75%)}}</style></head>
<body><model-viewer src="{source}" camera-controls touch-action="pan-y" auto-rotate shadow-intensity="0.7" interaction-prompt="none" alt="Generated 3D model"></model-viewer></body></html>""",
        headers={"Cache-Control":"no-store","Referrer-Policy":"no-referrer"})


@app.get("/preview/{job}")
def preview(job: str, expires: int, signature: str):
    check_ticket(job, expires, signature)
    return FileResponse(model_path(job_dir(job)), media_type="model/gltf-binary",
                        headers={"Cache-Control":"no-store","Referrer-Policy":"no-referrer"})


@app.on_event("startup")
def recover():
    # Restarted servers do not silently rerun previous GPU jobs.
    for d in ROOT.iterdir():
        if d.is_dir() and (d / "job.json").is_file() and read(d)["status"] in ("queued", "running"):
            record(d, status="failed", message="Server restarted during generation; submit a new job.")
            for v in VIEWS:
                (d / f"{v}.png").unlink(missing_ok=True)
            (d / "model.tmp.glb").unlink(missing_ok=True)
