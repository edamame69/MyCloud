# MyCloud backend — local development

The application requires `MYCLOUD_DB_PASSWORD` and `MYCLOUD_JWT_SECRET` in its process environment. The ignored local `.env` contains the development values. Do not commit or print them. Spring Boot does not automatically load `.env`: export its variables when running Maven, or provide both variables in IntelliJ's run/test configuration.

`MYCLOUD_JWT_SECRET` must be Base64 encoding of at least 32 cryptographically random bytes. It is a signing key, not a user password or the database password. Keep the same key across restarts; changing it invalidates tokens issued with the previous key. There is no default application signing key. For a fresh environment, generate a new random key locally and store it securely.

JWT issuance uses HS256 through Spring Security's `JwtEncoder`. Claims are `sub` (user UUID), `iat`, `exp` (30 minutes after issue), and `iss` (`https://mycloud.local`, an identifier only). No request is sent to the issuer URL. There is no refresh token in this slice.

Registration and login are implemented, including the learner-written `AuthService` methods. Login finds the user by email, checks the supplied password with `PasswordEncoder.matches`, and returns a signed access token. Unknown email and wrong password return the same 401 message. `AuthLoginTest` runs the real database-backed login checks in the default test suite. IntelliJ's bundled Maven is the working Maven installation for this project.

JWT verification is wired through a Spring Security filter chain for `/api/users/**`, `/api/files/**`, and `/api/folders/**`. The decoder checks HS256 signature, issuer, required expiration, optional not-before time, and a UUID subject, using the same local signing key with no network requests. This application currently issues and verifies tokens on the same clock, with no expiration leeway.

`GET /api/users/me` requires a valid Bearer JWT. The controller reads the verified `sub` and the service uses it to load the user from PostgreSQL. The response contains `id`, `email`, `firstName`, and `lastName`. Missing or invalid tokens and tokens whose user is missing return the same 401 response. `UserSecurityTest` and `UserMeTest` exercise these paths in the default test suite.

Each file and folder has a required `owner_id` foreign key to `users.id`. The backend uses the verified JWT subject to assign ownership when creating resources and to enforce access when listing, reading, or deleting them. Requests for another account's existing resource return `403 Forbidden`. `ResourceOwnershipTest` verifies access across accounts and checks the PostgreSQL constraints on a fresh schema.

## S3 configuration

Set `MYCLOUD_S3_BUCKET` and `MYCLOUD_S3_REGION` in the backend process environment for live transfers. Use a private bucket with Block Public Access and Versioning enabled in the AWS project's selected Region. If you use a named profile with `aws login`, also set `AWS_PROFILE` for the backend process. The AWS SDK uses its credential provider chain. The AWS identity needs access to write objects, read object metadata, and read a specific object version. [S3 presigned URLs](https://docs.aws.amazon.com/AmazonS3/latest/userguide/using-presigned-url.html)

## Test a file transfer over HTTP

Use a fresh disposable text file. Send the MyCloud bearer token only to the MyCloud API. The requests to S3 use the returned presigned URLs, which are signed for five minutes.

| Step | Request | Expected result |
| --- | --- | --- |
| 1 | `POST /api/files/upload-request` with `name`, `sizeBytes`, `contentType`, and optional `folderId` | `201` with `fileId`, `uploadUrl`, and `expiresAt`. Metadata is `PENDING`. |
| 2 | `POST /api/files/{id}/upload-started` with no body | `204`. Metadata is `UPLOADING`. |
| 3 | `PUT` to `uploadUrl` with the raw file bytes | S3 returns `200`. In Postman, use **Body → binary**. |
| 4 | `POST /api/files/{id}/complete` with no body | `204` after the backend verifies the S3 content length and records the S3 version as `READY`. |
| 5 | `GET /api/files/{id}/download` | `200` with `downloadUrl` signed for the saved S3 version. |
| 6 | `GET` the `downloadUrl` | S3 returns the file bytes. Compare them against the original. |

Use the `fileId` from step 1 wherever the route contains `{id}`. `contentType` is stored in PostgreSQL and is optional for the signature. A size mismatch returns `409` and allows another PUT while the URL is valid. If the client stops retrying an `UPLOADING` file, call `POST /api/files/{id}/upload-failed` to record `FAILED`. Repeating a successful `complete` or `upload-failed` returns `204`. A file can also be completed from `PENDING` for compatibility with earlier clients. `GET /api/files/{id}` exposes the status.

`src/main/resources/upgrade-file-status.sql` runs at startup to update an existing `files` table and preserve legacy records. Hibernate still manages local schema creation. The database column `lock_version` protects concurrent updates to a file row. The separate `s3_version_id` identifies the content confirmed by `complete`.

The Maven suite uses PostgreSQL. The concurrent transition test controls the S3 response with a mock to exercise the race predictably. Use the HTTP sequence above for live S3 verification.
