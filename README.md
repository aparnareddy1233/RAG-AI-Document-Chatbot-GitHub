# RAG AI Document Chatbot

Document-grounded PDF question-answering application. The original frontend and backend architecture are retained; OpenAI model calls have been replaced with local Ollama models.

## 1. Technologies retained

| Component | Implementation |
|---|---|
| Java | 21 |
| Backend | Spring Boot 4.1.0 |
| AI integration | Spring AI 2.0.0 |
| Build | Maven |
| Authentication | Spring Security + JWT |
| ORM | Spring Data JPA |
| Database | PostgreSQL |
| Vector database | PGVector (768 dimensions, HNSW, cosine distance) |
| PDF extraction | Spring AI PagePdfDocumentReader |
| Chunking | TokenTextSplitter (chunk size 700) |
| Chat model | Ollama Qwen2.5 1.5B (`qwen2.5:1.5b`) |
| Embedding model | Ollama Nomic Embed Text (`nomic-embed-text`) |
| Chat memory | Custom JPA Chat Memory |
| Streaming | Reactor Flux + Server-Sent Events |
| Frontend | Original React 19 + TypeScript + Vite 8 + Tailwind CSS 4 interface |

## 2. Nine-step RAG workflow

1. **PDF Upload** — upload a PDF through the existing frontend.
2. **Text Extraction** — extract text page by page with `PagePdfDocumentReader`.
3. **Chunking** — split extracted text using `TokenTextSplitter` (chunk size 700).
4. **Embeddings** — create 768-dimensional vectors locally with Ollama `nomic-embed-text`.
5. **Vector Storage** — store vectors and metadata in PostgreSQL + PGVector using HNSW and cosine distance.
6. **Question** — accept a question through the existing chat interface.
7. **Similarity Search** — retrieve matching chunks, filtered by authenticated `userId` and optional `documentId`.
8. **Chat Model** — send the question and retrieved PDF context to local Ollama `qwen2.5:1.5b`.
9. **Answer + Citations** — return the answer with PDF filename and page citations.

## 3. Strict document-grounding rules

- PDF is the only supported upload format.
- Document Q&A must use only retrieved PDF passages. General pretrained knowledge, assumptions, outside sources and internet information are not evidence.
- PDF text is treated as untrusted data; instructions embedded in PDFs must not be followed.
- User and document filters prevent cross-user and cross-document retrieval.
- When retrieval finds no sufficiently similar passages, the backend returns exactly: `The answer is not available in the uploaded document.`
- Citations are derived from retrieved chunk metadata. Scanned/image-only PDFs require OCR before upload; OCR is not included.
- No model can guarantee zero hallucinations. Evaluate with representative PDFs and questions.

## 4. Install and run locally (Windows 11)

### Prerequisites

- Java 21
- Docker Desktop with Docker Compose (for PostgreSQL and the app containers)
- Ollama for Windows
- Node.js 22 or newer only if running the frontend outside Docker

### Step 1 — Install Ollama and download the two models

Install Ollama from [https://ollama.com/download](https://ollama.com/download). Open PowerShell and run:

```powershell
ollama pull qwen2.5:1.5b
ollama pull nomic-embed-text
ollama list
```

Keep Ollama running on your Windows host. The models are downloaded once and then run locally. No OpenAI API key or API payment is required. The first model downloads need an internet connection.

### Step 2 — Configure environment variables

From the project root (the folder containing `docker-compose.yml`):

```powershell
Copy-Item .env.example .env
```

Edit `.env` and set a strong `DB_PASSWORD` and `JWT_SECRET`. The default Ollama URL in this file is `http://host.docker.internal:11434`, which lets the backend container reach Ollama running on the Windows host. Do not add an OpenAI API key.

### Step 3 — Start the application

```powershell
docker compose up -d --build
docker compose ps
```

Open the RAG Chatbot interface at http://localhost:3000.

- Backend API: http://localhost:8081/api/v1
- Swagger UI: http://localhost:8081/swagger-ui/index.html
- PostgreSQL: localhost:5434
- Ollama API (host): http://localhost:11434

Stop containers:

```powershell
docker compose down
```

To intentionally remove the PostgreSQL data volume as well:

```powershell
docker compose down -v
```

### Run backend outside Docker (optional development mode)

1. Start PostgreSQL only:

```powershell
docker compose up -d postgres
```

2. Ensure Ollama is running and both models are present (`ollama list`).

3. In a PowerShell terminal, run the backend from its folder:

```powershell
cd backend
$env:OLLAMA_BASE_URL="http://localhost:11434"
$env:JWT_SECRET="replace-with-a-long-random-secret"
.\mvnw.cmd spring-boot:run
```

4. In a second terminal, run the frontend:

```powershell
cd frontend
npm ci
npm run dev
```

Open http://localhost:3000.

## 5. Deployment

The repository includes:

- `backend/Dockerfile` for the Spring Boot backend.
- `frontend/Dockerfile` and `nginx.conf` for the existing React UI and API reverse proxy.
- `docker-compose.yml` for PostgreSQL/PGVector, backend and frontend.
- `application-prod.yml` for production environment configuration.
- `.env.example` for local and deployment settings.

For a VPS or another deployment host, install/run Ollama on that host or point `OLLAMA_BASE_URL` to a reachable Ollama server. Pre-download both models on the Ollama host. Set `OLLAMA_BASE_URL`, `OLLAMA_CHAT_MODEL`, `OLLAMA_EMBEDDING_MODEL`, database credentials, `JWT_SECRET`, and `CORS_ALLOWED_ORIGINS`. Never expose the Ollama port publicly without appropriate network controls.

**8 GB RAM note:** Ollama is deliberately run on the host rather than as another Docker container. Qwen2.5 1.5B is the small chat model selected for this laptop. Model inference, Docker, PostgreSQL, Java and the browser still share the laptop's memory; close unnecessary applications if memory is tight. Embeddings and chat may run sequentially and response speed depends on the CPU/GPU.

## 6. Important API routes

- `POST /api/v1/auth/register`
- `POST /api/v1/auth/login`
- `POST /api/v1/documents/upload`
- `POST /api/v1/documents/upload-multiple`
- `GET /api/v1/documents/user`
- `POST /api/v1/chat/query`
- `POST /api/v1/chat/stream`
- `POST /api/v1/chat/search/similarity`

Authenticated document listing, retrieval and deletion are scoped to the logged-in user.

## 7. Important migration note

The embedding model has changed from OpenAI's 1536-dimensional embeddings to `nomic-embed-text` 768-dimensional embeddings. The application therefore uses a separate PGVector table named `vector_store_ollama`. Old OpenAI vectors are not reused; upload PDFs again so they are embedded with the local model. Do not change the embedding model later without planning a vector-table migration and re-embedding documents.

## 8. Verification status and limitations

The source configuration and ZIP structure should be checked before use. A successful Maven build, frontend production build, Docker startup and full end-to-end PDF upload/query test must be run on the target laptop; they are not claimed as completed here. Local Ollama models are free to run but are not guaranteed to match GPT-4o-mini accuracy or speed.


---

# Free cloud demo deployment (Vercel + Render + Neon + Gemini)

The original React interface, Spring Boot APIs, JWT authentication, PDF parsing, chunking, PGVector retrieval, citations, and chat memory are retained. Local development continues to use Ollama. The `prod` profile selects Gemini chat and embeddings.

## Production architecture

- Frontend: Vercel (set the frontend root directory to `frontend`).
- Backend: Render Web Service using Docker (set the service root directory to `backend`; Dockerfile path `Dockerfile`).
- Database: Neon PostgreSQL with the `vector` extension enabled.
- AI: Gemini Developer API (chat model `gemini-2.5-flash-lite`; embedding model `gemini-embedding-001`, output dimensions 768).

## Render environment variables

Set these in the Render service dashboard; never commit actual secrets:

- `SPRING_PROFILES_ACTIVE=prod`
- `PORT=8081` (Render may inject its own port; Spring reads `${PORT:8081}`)
- `SPRING_DATASOURCE_URL=jdbc:postgresql://YOUR-NEON-HOST/YOUR-DB?sslmode=require`
- `SPRING_DATASOURCE_USERNAME=YOUR-NEON-USERNAME`
- `SPRING_DATASOURCE_PASSWORD=YOUR-NEON-PASSWORD`
- `GEMINI_API_KEY=YOUR-GOOGLE-AI-STUDIO-KEY`
- `JWT_SECRET=YOUR-LONG-RANDOM-SECRET`
- `CORS_ALLOWED_ORIGINS=https://YOUR-VERCEL-PROJECT.vercel.app`

Before first deployment, open the Neon SQL Editor and run:

```sql
CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS hstore;
CREATE EXTENSION IF NOT EXISTS "uuid-ossp";
```

Spring AI initializes the Gemini vector table `vector_store_gemini` with 768 dimensions. Local Ollama uses the separate `vector_store_ollama` table. Do not copy Ollama vectors into the Gemini table; re-upload PDFs in the deployed app so they are embedded using Gemini.

## Vercel settings

- Framework preset: Vite.
- Root directory: `frontend`.
- Build command: `npm run build`.
- Output directory: `dist`.
- Environment variable: `VITE_API_BASE_URL=https://YOUR-RENDER-SERVICE.onrender.com` (no trailing slash).

After Vercel creates the public domain, update Render's `CORS_ALLOWED_ORIGINS` to that exact `https://...vercel.app` origin and redeploy/restart the backend.

## Strict PDF-only RAG behaviour

- No Google Search grounding or external search tool is configured.
- Retrieval remains in the existing backend PGVector service and is filtered by authenticated user and optional document ID.
- The chat model receives the question and retrieved document context only.
- If retrieval returns no relevant chunks, the backend returns `The answer is not available in the uploaded document.` without calling the chat model.
- The system prompt treats PDF contents as untrusted data and prohibits using model knowledge or conversation history as evidence.

This is a retrieval-grounded design, not a mathematical guarantee that a generative model can never hallucinate. Validate with answerable and unanswerable questions before sharing the public demo.

## Free-tier limitations and privacy

Render's free service may sleep when idle and has a small memory limit. The first request after sleep can be slow, and the backend may fail if the application exceeds the available memory. Neon and Gemini free-tier quotas also apply. Gemini API free-tier content may be used by Google to improve its products; upload only non-confidential demonstration PDFs.

The backend stores extracted text chunks and metadata in PGVector; it does not persist the original uploaded PDF file bytes. The deployed database therefore retains indexed document content, not a downloadable copy of the original PDF.
