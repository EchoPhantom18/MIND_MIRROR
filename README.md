# Mind Mirror

Mind Mirror is a self-contained Java full-stack app inspired by the VORTEX brief. It accepts journal entries plus mood, sleep, and activity context, then produces sentiment analysis, emotion detection, longitudinal patterns, reflective prompts, and self-awareness nudges.

## What is included

- Login-first experience with sign in, registration, demo access, and logout
- Dark neon UI based on the provided reference image
- Java backend with static file hosting and JSON APIs
- Local file-backed persistence in `data/store.json`
- Live model integration for:
  - `cardiffnlp/twitter-roberta-base-sentiment`
  - `j-hartmann/emotion-english-distilroberta-base`
- Local heuristic fallback when `HUGGING_FACE_TOKEN` is not configured

## Run

From `C:\new mind mirror`:

```powershell
./start.ps1
```

Then open [http://localhost:8080](http://localhost:8080).

## Demo account

- Email: `demo@mindmirror.ai`
- Password: `MindMirror123!`

## Live model setup

If you want the backend to call the exact Hugging Face models from the PDF, set an environment variable before running:

```powershell
$env:HUGGING_FACE_TOKEN = "your_token_here"
./start.ps1
```

Without that token, the app still runs fully using a local fallback analyzer.

## Deploy

Mind Mirror already supports a dynamic `PORT`, so it can run on most VPS and Docker-based platforms.

### Option 1: Render deploy

This repo includes [render.yaml](render.yaml) so Render can create the service as a Docker web service.

1. Push the latest code to GitHub.
2. In Render, choose **New +** -> **Blueprint**.
3. Select this repo and let Render read `render.yaml`.
4. When prompted, provide `HUGGING_FACE_TOKEN` only if you want live model calls.
5. Keep the disk mounted at `/app/data` so journals and users persist after redeploys.

The included blueprint creates a Docker web service, uses `/` as the health check path, and provisions a persistent disk.

### Option 2: Docker deploy

Build the image:

```powershell
docker build -t mind-mirror .
```

Run it locally or on a server:

```powershell
docker run -d --name mind-mirror -p 8080:8080 -e PORT=8080 -e HUGGING_FACE_TOKEN=your_token_here -v mindmirror-data:/app/data mind-mirror
```

Open `http://localhost:8080` after the container starts.

### Option 3: Linux VPS deploy

Install Java 21, copy the project to the server, then run:

```bash
chmod +x start.sh
PORT=8080 HUGGING_FACE_TOKEN=your_token_here ./start.sh
```

For a real domain, place Nginx or Apache in front of the app and proxy traffic to the app port.

### Deploy notes

- The app stores users and journals in `data/store.json`.
- On Render, Railway, a VPS, or Docker, attach a persistent disk or volume to `/app/data` or your data will reset on redeploy.
- Render persistent disks require a paid web service plan, so use at least the Starter plan for production persistence.
- `HUGGING_FACE_TOKEN` is optional. Without it, the app still works using the built-in local analyzer.
- The included `Dockerfile` works for most hosts that support Docker images.

## API surface

- `POST /api/auth/register`
- `POST /api/auth/login`
- `GET /api/auth/me`
- `POST /api/auth/logout`
- `GET /api/config`
- `GET /api/journals`
- `POST /api/journals`
- `GET /api/dashboard`