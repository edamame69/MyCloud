# Reproduce the local sync benchmark

Use an isolated PostgreSQL database. The harness registers synthetic users, creates folders, and uploads seeded random files. The HTTP storage fixture holds versions in RAM for a single trial and its follow-up scans. PostgreSQL keeps the metadata until you retire the test database. Each invocation registers a fresh user. All API and storage endpoints use loopback.

## Setup

From the repository root, install the Python dependencies in the [CLI guide](../README.md). This example uses a disposable PostgreSQL instance on port 55483, a fresh user called `mycloud`, a database called `mycloud_bench`, Java 21+ and Maven. Set `MYCLOUD_DB_PASSWORD` for that instance in the shell. The following command starts the benchmark backend with fixture credentials. It needs no cloud login.

```bash
cd mycloud-backend
export SPRING_DATASOURCE_URL=jdbc:postgresql://127.0.0.1:55483/mycloud_bench
export MYCLOUD_JWT_SECRET="$(openssl rand -base64 48 | tr -d '\n')"
export \
    SERVER_PORT=18083 \
    SERVER_ADDRESS=127.0.0.1 \
    MYCLOUD_S3_BUCKET=mycloud-bench \
    MYCLOUD_S3_REGION=ap-southeast-1 \
    AWS_ACCESS_KEY_ID=fixture \
    AWS_SECRET_ACCESS_KEY=fixture \
    AWS_EC2_METADATA_DISABLED=true \
    AWS_ENDPOINT_URL_S3=http://127.0.0.1:19462 \
    AWS_CONFIG_FILE=/dev/null \
    AWS_SHARED_CREDENTIALS_FILE=/dev/null
./mvnw spring-boot:run
```

Use a separate shell at the repository root. The test and timing commands each start their own storage fixture, so run them in order.

```bash
cd mycloud-cli
.venv/bin/python -m unittest -v
.venv/bin/python benchmark/test_local.py
.venv/bin/python benchmark/run.py --files 200 --size 65536 --repeat 3 --output /tmp/mycloud-matrix.json
.venv/bin/python benchmark/run.py --files 10000 --size 1024 --workers 4 --repeat 1 --output /tmp/mycloud-scale.json
.venv/bin/python benchmark/summary.py /tmp/mycloud-matrix.json /tmp/mycloud-scale.json
```

The generator uses seed 5, 10 sibling directories and an empty directory. Each worker level targets a new folder. Each repetition shuffles levels deterministically. On the final 4-worker trial the harness reuses the folder and SQLite database to sync unchanged content, then changes every tenth file at the same size. It checks the returned bytes and SHA-256 outside the timed interval. See the [results](../../docs/phase-5a/README.md) for the measurement boundary.

The fixture verifies checksums, serves pinned versions and omits signature validation. The SDK endpoint override must point to the local fixture. Each timed CLI process checks that the supplied storage URL targets the loopback endpoint. The fixture dataset, SQLite state and signed URLs are excluded from the report. Stop the isolated backend when finished.
