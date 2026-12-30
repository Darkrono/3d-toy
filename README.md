# AngleForge 3D — Android + private GPU reconstruction

**Version 0.1.0 (source project)**

Native Android app source for uploading 2–4 photos of one subject, submitting a multi-view Hunyuan3D job on a private cloud GPU, rotating the model in an embedded 3D viewer, and saving a textured GLB file to the phone. It is not a trained model or an already-compiled APK. No cloud service has been provisioned.

## What's here

- `android/`: native Java Android application, four angle slots, camera/gallery, editable HTTPS GPU endpoint, access token, job polling, recent jobs, 360° viewer and Android file picker export.
- `backend/`: FastAPI job queue with Hunyuan3D-2mv shape generation, background removal, Hunyuan3D texture generation and GLB export.
- `.github/workflows/build-apk.yml`: Android build workflow that can produce an installable debug APK on GitHub Actions.
- `tests/test_api.py`: transport and authorization tests using a fake engine only; never used by the production server.

## Step 1 — Obtain and install the APK

### From GitHub Actions (no SDK on your phone needed)

1. The source and build workflow are already in this repository. This repository contains source code only. Never commit private reference photos, GPU access tokens, or generated personal models; use a private repository if you need to store confidential code.
2. Open the repository's **Actions** tab. The build runs automatically when Android code or the build workflow changes. You can also enable Actions if needed, choose **Build Android APK**, then **Run workflow**.
3. When the workflow succeeds, download the artifact named `AngleForge3D-Android-APK`. Unzip it to obtain `app-debug.apk`.
4. Open the APK on Android and follow Android's permission prompt to install apps from that source.

The workflow targets Android 8.0/API 26 and later, with Android 10+ needed for the native full-resolution camera option. A debug APK is intended for personal testing; a production release would need release signing and additional security and compatibility testing. A source ZIP cannot be installed directly.

### From a computer

Open `android/` as a Gradle project in Android Studio with JDK 17, Android SDK 35 and Gradle 8.9. Build the debug APK, or run `gradle assembleDebug` from the Android directory with those prerequisites installed. The output is `android/app/build/outputs/apk/debug/app-debug.apk`.

## Step 2 — Prepare a private GPU server

Choose a Linux NVIDIA CUDA GPU development instance, preferably with 32 GB or more VRAM for textured generation; smaller cards may work with memory tuning. The Hunyuan3D main repo cites 6 GB for geometry and 16 GB for geometry + textures, while its model zoo documentation cites 24.5 GB for the combined pipeline. Actual requirements may vary. The model's weights and CUDA libraries need additional storage and network access. The GPU is billed by your cloud provider; stop it when not in use.

On the GPU instance, install a CUDA-enabled PyTorch compatible with the machine, Python 3.10, git, curl, compiler tools and the CUDA dev toolkit (nvcc). Review the model license:
https://github.com/Tencent-Hunyuan/Hunyuan3D-2

Copy the backend directory to the GPU machine. In an activated Python virtual environment:

```bash
cd backend
bash setup-gpu.sh
export ANGLEFORGE_TOKEN="$(python -c 'import secrets; print(secrets.token_urlsafe(40))')"
export ANGLEFORGE_DATA="$HOME/angleforge-jobs"
# Store the token securely; it is entered in the app. Don't post it anywhere.
printf 'Server access token: %s\n' "$ANGLEFORGE_TOKEN"
uvicorn server:app --host 127.0.0.1 --port 8000 --workers 1
```

Run through a private HTTPS endpoint on the cloud provider or a reverse proxy with TLS. The APK rejects plain HTTP. If the provider's authenticated HTTPS proxy requires browser authentication or special cookies, use an endpoint designed to support API requests with this app's Bearer token. Configure the reverse proxy to forward the Authorization header and allow up to 65 MB upload and long request timeouts. Do not expose other ports publicly. Use a private token and only give it to authorized users. The first run downloads the model weights; inference is then on your server.

The backend scripts require Internet access to install dependencies and download weights, and are not verified against a real GPU in this workspace. The exact PyTorch/CUDA version should be chosen from the upstream installation guide and GPU provider image. If upstream packaging changes, adjust the setup script accordingly.

## Step 3 — Use the app

- In the APK, tap **Server** and enter the HTTPS endpoint and secret token.
- Select front, left, back, and right photos from the gallery or capture new photos. Use at least the front plus one other angle.
- For best results, keep the subject still, show the whole subject in each photo, use consistent lighting, and avoid a cluttered background.
- Leave texture generation enabled for a colored model; disable it for geometry-only generation.
- Tap **Generate 3D model** and confirm the cloud processing.
- When complete, rotate or zoom the 3D preview and tap **Save GLB** to save to the phone.
- **My models** shows retained jobs on your server.

## Privacy and limitations

- Photos go only to the configured backend, not Meshy or Creative Claw. The backend normalizes and removes the source photos after job completion or failure; generated 3D models remain on the server until explicitly deleted. Use a private disk and securely remove unwanted models. The camera option saves captured images in the phone gallery.
- Hunyuan3D may infer unseen details, change facial likeness, produce artifacts, or fuse limbs. Four photos are not a precision 3D scan. Adult/child age and clothing remain as shown in references, but exact likeness is not guaranteed.
- The MVP exports GLB (with textures if selected), not OBJ or STL. GLB can be converted later in Blender. It does not rig characters, generate animations, or guarantee printable meshes.
- Uploads have a 15 MB per-image limit. Jobs run serially on one GPU worker. No payments, billing, or multi-user controls are included.
- The access token is stored in Android app-private preferences, with backup disabled. This is personal-use software rather than a hardened production auth system. Signed preview links expire after 30 minutes. Reopen a completed model to refresh its preview.
- Deleting a finished model is supported by the authenticated `DELETE /jobs/{id}` API; the Android MVP does not expose a delete button.
- The app is designed not to send reference photos to other model services. The viewer JavaScript is served locally by your backend, with one-time setup fetching the library.

## Testing performed

```bash
python -m pip install -r backend/requirements.txt httpx
python tests/test_api.py
python -m compileall -q backend tests
bash -n backend/setup-gpu.sh
```

All four backend API tests passed in the creation workspace. The worker was replaced in tests with a deterministic test engine; actual AI generation and Android compilation/device behavior have **not** been tested. The creation workspace has no Android SDK, Gradle, or CUDA GPU. No APK binary is included.

## Real inference references

- https://github.com/Tencent-Hunyuan/Hunyuan3D-2
- https://github.com/Tencent-Hunyuan/Hunyuan3D-2/blob/main/examples/shape_gen_multiview.py
- https://github.com/Tencent-Hunyuan/Hunyuan3D-2/blob/main/examples/fast_texture_gen_multiview.py
- https://github.com/Tencent-Hunyuan/Hunyuan3D-2/blob/main/gradio_app.py

AngleForge is a separate application using the upstream model. Review upstream model and dependency licenses before any public or commercial deployment.
