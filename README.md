# MyCloud

MyCloud is a personal cloud storage project built with Java, Spring Boot, PostgreSQL, and Amazon S3. Phase 4 delivers upload and download with a private S3 bucket. Phase 5 starts with a minimal Next.js login flow.

## Implemented

- Register and log in with Argon2id password hashing and signed JWT access tokens. `GET /api/users/me` returns the authenticated profile.
- Create and list nested folders, and list, read, and delete file metadata. Each account can access only its own files and folders.
- Transfer file bytes directly between the client and S3 using presigned URLs. PostgreSQL tracks upload status and the confirmed S3 object version.
- Automated tests cover authentication, resource ownership, PostgreSQL persistence, and concurrent upload state changes.

| Method | Endpoint | Access |
| --- | --- | --- |
| GET | `/api/health` | Public |
| POST | `/api/auth/register`, `/api/auth/login` | Public |
| GET | `/api/users/me` | Bearer JWT |
| GET, POST | `/api/folders` | Bearer JWT, owner access |
| GET, POST | `/api/files` | Bearer JWT, owner access |
| GET, DELETE | `/api/files/{id}` | Bearer JWT, owner access |
| POST | `/api/files/upload-request` | Bearer JWT, owner access |
| POST | `/api/files/{id}/upload-started`, `/api/files/{id}/complete`, `/api/files/{id}/upload-failed` | Bearer JWT, owner access |
| GET | `/api/files/{id}/download` | Bearer JWT, owner access, file must be `READY` |

`POST /api/files` creates metadata only. Use `/upload-request` to begin a real upload. `DELETE /api/files/{id}` currently removes the database record only.

## Run locally

Requirements: JDK 21 or newer, Maven 3.9, and Docker Compose. Create `mycloud-backend/.env` with your own `MYCLOUD_DB_PASSWORD` and `MYCLOUD_JWT_SECRET`. The JWT secret is a Base64 value from `openssl rand -base64 32`. PostgreSQL uses local port `5433`.

```bash
cd mycloud-backend
set -a
source .env
set +a
docker compose up -d
docker compose exec db pg_isready -U mycloud -d mycloud
mvn clean test
mvn spring-boot:run
```

Once the app starts, call `GET http://localhost:8080/api/health`. Register with `email`, `firstName`, `lastName`, and `password`. Log in with `email` and `password`, then send the returned `accessToken` as `Authorization: Bearer <accessToken>` to the protected endpoints. See [backend setup](mycloud-backend/README.md) for configuration.

## Continue development

- Start with the [Phase 5 handoff](docs/phase-5-handoff.md) for the current checkpoint and the first frontend task.
- Review Phase 4 with the [active recall questions](docs/phase-4-active-recall.md).
- Phase 6 covers HTTPS deployment and a separate recruiter demo environment.
