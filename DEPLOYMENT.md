# Free Demo Deployment Guide

This deployment keeps the existing React UI and Spring Boot REST API. Local development uses Ollama; the production profile uses Gemini Developer API. PostgreSQL + PGVector remains the vector database.

## Services

- Vercel: React/Vite frontend (`frontend` directory)
- Render: Spring Boot Docker backend (`backend` directory)
- Neon: PostgreSQL with PGVector
- Google AI Studio: Gemini chat and text embeddings

## 1. Create Neon database

1. Create a Neon project and database.
2. Copy its JDBC connection details. Use SSL in the JDBC URL:
   `jdbc:postgresql://YOUR-NEON-HOST/YOUR-DB?sslmode=require`
3. In Neon SQL Editor, run:

```sql
CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS hstore;
CREATE EXTENSION IF NOT EXISTS "uuid-ossp";
```

The application creates the `vector_store_gemini` table with 768-dimensional vectors on first startup. The local Ollama profile continues to use `vector_store_ollama`.

## 2. Create Gemini API key

1. Open https://aistudio.google.com/app/apikey
2. Create an API key.
3. Keep it private. Add it only to Render environment variables; never place it in frontend code or GitHub.
4. This project does not enable Google Search grounding or external search tools.

Free-tier quotas and model availability are controlled by Google and may change. Google states that free-tier submitted content may be used to improve its products. Use only non-confidential sample PDFs for a public demo.

## 3. Deploy backend to Render

1. Push the project to a private GitHub repository.
2. In Render, create a new Blueprint and select the repository. The included `render.yaml` describes the free Docker web service.
3. If creating the service manually, use:
   - Runtime: Docker
   - Root Directory: `backend`
   - Dockerfile Path: `./Dockerfile`
   - Plan: Free
4. Add these environment variables:

| Key | Value |
|---|---|
| `SPRING_PROFILES_ACTIVE` | `prod` |
| `SPRING_DATASOURCE_URL` | Neon JDBC URL with `sslmode=require` |
| `SPRING_DATASOURCE_USERNAME` | Neon database username |
| `SPRING_DATASOURCE_PASSWORD` | Neon database password |
| `GEMINI_API_KEY` | Google AI Studio API key |
| `JWT_SECRET` | Long random secret (at least 32 characters) |
| `CORS_ALLOWED_ORIGINS` | Your exact Vercel HTTPS origin, added after frontend deployment |

Render injects `PORT`; the app listens on it. Wait for the first deployment and inspect logs for successful Spring Boot startup and PGVector initialization.

## 4. Deploy frontend to Vercel

1. Import the same GitHub repository into Vercel.
2. Set Root Directory to `frontend`.
3. Framework preset: Vite.
4. Build command: `npm run build`.
5. Output directory: `dist`.
6. Add environment variable:
   `VITE_API_BASE_URL=https://YOUR-RENDER-SERVICE.onrender.com`
   Do not add a trailing slash.
7. Deploy and copy the generated `https://...vercel.app` URL.
8. Return to Render and set `CORS_ALLOWED_ORIGINS` to that exact Vercel URL, then restart/redeploy the backend.

## 5. Test before sharing

1. Open the Vercel URL in an incognito window.
2. Register and log in.
3. Upload a text-based PDF (scanned image-only PDFs are not OCR-processed).
4. Ask a question whose answer is explicitly present in the PDF; check the answer and page citation.
5. Ask a question that is not answered in the PDF; expected response:
   `The answer is not available in the uploaded document.`
6. Upload a second PDF and verify that retrieval does not mix the first user's or another document's content.

## Important limits

- Render Free has limited CPU/RAM and sleeps after inactivity. The first request after sleeping can take time. Spring Boot may exceed the 512 MB free instance memory limit; successful deployment and real PDF tests must be confirmed from Render logs.
- Neon and Gemini have free-tier quotas and can change their limits.
- The original PDF bytes are not retained by the current backend. Extracted chunks, vectors, metadata and chat data are stored in PostgreSQL. This is sufficient for Q&A after upload, but there is no original-file download feature.
- Ollama vectors and Gemini vectors are not interchangeable. Production uses a separate 768-dimensional `vector_store_gemini` table. Re-upload PDFs in the cloud app to create Gemini embeddings; do not copy local Ollama vectors into Neon.
- Do not upload confidential PDFs to Gemini's free tier because Google's free-tier data-use terms may allow submitted content to be used to improve products.
