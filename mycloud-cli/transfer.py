"""One-way sync. Worker threads handle bytes. The coordinator commits history."""

import base64
import hashlib
import mimetypes
import os
import time
from collections import Counter
from concurrent.futures import FIRST_COMPLETED, ThreadPoolExecutor, wait
from contextlib import closing
from dataclasses import dataclass, field
from http.client import HTTPException
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request, urlopen
from uuid import UUID

import mycloud_api as api
from history_db import Baseline, History
from scanner import scan_directory
from sync import both_changed, build_folder_map, index_files

DEFAULT_DB = Path.home() / ".mycloud" / "history.sqlite3"


@dataclass
class Report:
    counts: Counter = field(default_factory=Counter)
    conflicts: list[str] = field(default_factory=list)
    errors: list[str] = field(default_factory=list)
    unverified: list[str] = field(default_factory=list)
    bytes_uploaded: int = 0

    def display(self):
        print(f"Đã tải {self.counts['uploaded']} tệp ({self.bytes_uploaded:,} byte), "
              f"trùng nội dung {self.counts['same']}, chỉ MyCloud thay đổi {self.counts['remote']}.")
        for label, details in [("Thiếu SHA-256, đã bỏ qua", self.unverified),
                               ("Xung đột", self.conflicts), ("Lỗi", self.errors)]:
            if details:
                print(f"{label} ({len(details)})")
                for item in sorted(details):
                    print(f"  - {item}")


@dataclass(frozen=True)
class Result:
    status: str
    mark: Baseline | None = None
    size: int = 0


def upload_file(url: str, stream, size: int, content_type: str, sha: str):
    stream.seek(0)
    checksum = base64.b64encode(bytes.fromhex(sha)).decode("ascii")
    request = Request(url, method="PUT", data=stream, headers={
        "Content-Type": content_type,
        "Content-Length": str(size),
        "x-amz-checksum-sha256": checksum,
    })
    try:
        with urlopen(request, timeout=30) as response:
            if response.status != 200:
                raise api.SyncError(f"Kho lưu trữ trả về HTTP {response.status}.", response.status)
    except HTTPError as error:
        error.close()
        if error.code == 403:
            # A signed URL may expire before PUT. Ask MyCloud for a fresh plan.
            raise api.SyncError("URL tải tệp đã hết hạn hoặc bị từ chối (HTTP 403).", 503) from None
        raise api.SyncError(f"Kho lưu trữ trả về HTTP {error.code}.", error.code) from None
    except (OSError, HTTPException):
        raise api.SyncError("Mất kết nối khi gửi tệp.", 503) from None
    except ValueError:
        raise api.SyncError("URL tải lên không hợp lệ.") from None


def send_file(token, stream, payload, sha, size, content_type):
    """Re-prepare after a failed PUT. Retry completion alone after a lost acknowledgement."""
    completion = None
    for attempt in range(3):
        try:
            if completion is None:
                plan = api.sync_request(token, "/files/sync-request", payload)
                file_id = str(UUID(plan["fileId"]))
                if plan["unchanged"] is True:
                    return Result("same", Baseline(file_id, sha))
                attempt_id = str(UUID(plan["attemptId"]))
                upload_file(plan["uploadUrl"], stream, size, content_type, sha)
                completion = f"/files/{file_id}/sync-complete/{attempt_id}"
            if api.sync_request(token, completion) is not None:
                raise api.SyncError("MyCloud chưa xác nhận tải thành công.")
            return Result("uploaded", Baseline(file_id, sha), size)
        except api.SyncError as error:
            if error.status == 409:
                return Result("conflict")
            if attempt == 2 or not error.transient:
                raise
            time.sleep(0.2 * 2 ** attempt)
        except (KeyError, TypeError, ValueError, AttributeError):
            raise api.SyncError("Kế hoạch tải tệp không hợp lệ.") from None


def sync_one(token, path, folder_id, remote, previous, client_id):
    if remote and (not remote.get("id") or not remote.get("status")):
        raise api.SyncError("Thiếu mã tệp hoặc trạng thái từ MyCloud.")
    if remote and remote["status"] == "READY" and not remote.get("sha256"):
        return Result("unverified")
    with path.open("rb") as stream:
        size = os.fstat(stream.fileno()).st_size
        sha = hashlib.file_digest(stream, "sha256").hexdigest()
        previous_id = previous_sha = None
        if remote and remote["status"] == "READY":
            cloud = remote["sha256"]
            if sha == cloud:
                current = Baseline(remote["id"], sha)
                return Result("same", current if current != previous else None)
            if previous is None or previous.file_id != remote["id"]:
                return Result("conflict")
            if both_changed(previous.sha256, sha, cloud):
                return Result("conflict")
            if cloud != previous.sha256:
                return Result("remote")
            previous_id, previous_sha = previous
        elif remote and remote["status"] != "UPLOADING":
            return Result("conflict")

        mime = mimetypes.guess_type(path.name)[0] or "application/octet-stream"
        payload = {
            "file": {"name": path.name, "sizeBytes": size, "contentType": mime, "folderId": folder_id},
            "sha256": sha, "clientId": client_id, "previousFileId": previous_id, "previousSha256": previous_sha,
        }
        return send_file(token, stream, payload, sha, size, mime)


def sync_files(root, token, folder_map, files, history, workers):
    if not 1 <= workers <= 32:
        raise ValueError("Số luồng phải từ 1 đến 32.")
    index = index_files(token, folder_map, files)
    report = Report()
    queue = iter(files)
    pending = {}
    expired = False

    with ThreadPoolExecutor(max_workers=workers) as pool:
        while True:
            while len(pending) < workers and not expired:
                relative = next(queue, None)
                if relative is None:
                    break
                path = root / relative
                folder_id = folder_map[relative.parent]
                remote = index[folder_id].get(path.name)
                previous = history.lookup(path, folder_id)
                job = pool.submit(sync_one, token, path, folder_id, remote, previous, history.client_id)
                pending[job] = (relative, folder_id)
            if not pending:
                break

            finished, _ = wait(pending, return_when=FIRST_COMPLETED)
            for job in finished:
                relative, folder_id = pending.pop(job)
                try:
                    result = job.result()
                except (api.SyncError, OSError) as error:
                    report.errors.append(f"{relative} — {error}")
                    if isinstance(error, api.SyncError) and error.status == 401:
                        expired = True
                    continue
                if result.mark:
                    history.record(root / relative, folder_id, result.mark)
                report.counts[result.status] += 1
                report.bytes_uploaded += result.size
                if result.status == "conflict":
                    report.conflicts.append(str(relative))
                elif result.status == "unverified":
                    report.unverified.append(str(relative))
    if expired:
        report.errors.append("Phiên đã hết hiệu lực. Đăng nhập và chạy lại để quét từ đầu.")
    return report


def transfer_directory(root, access_token, destination_id, workers=4, database=DEFAULT_DB):
    directories, files = scan_directory(root)
    folder_map = build_folder_map(root, directories, access_token, destination_id)
    return transfer(access_token, root, folder_map, files, workers, database)


def transfer_file(access_token, path, folder_id, database=DEFAULT_DB):
    return transfer(access_token, path.parent, {Path("."): folder_id}, [Path(path.name)], 1, database)


def transfer(token, root, folder_map, files, workers, database):
    account = api.sync_request(token, "/users/me", method="GET")
    if not account or not isinstance(account.get("id"), str) or not account["id"].strip():
        raise api.SyncError("Không thể xác định tài khoản MyCloud.")
    account_id = account["id"]
    with closing(History(database, api.API_BASE_URL, account_id)) as history:
        return sync_files(root, token, folder_map, files, history, workers)
