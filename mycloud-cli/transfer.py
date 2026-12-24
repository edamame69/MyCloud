"""Single-file transfer and its MyCloud upload lifecycle."""

import mimetypes
import sys
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen

from mycloud_api import request_upload, update_upload_status


class UploadError(Exception):
    def __init__(self, message, uncertain=False):
        super().__init__(message)
        self.uncertain = uncertain


def upload_file(upload_url: str, path: Path, content_type: str) -> int:
    try:
        file_data = path.read_bytes()
    except OSError:
        raise UploadError("Không thể đọc tệp. Vui lòng kiểm tra lại đường dẫn và quyền truy cập.") from None

    try:
        request = Request(
            upload_url,
            data=file_data,
            headers={"Content-Type": content_type},
            method="PUT",
        )
        with urlopen(request, timeout=30) as response:
            status_code = response.status
    except HTTPError as error:
        status_code = error.code
        error.close()
        if status_code == 403:
            raise UploadError("URL tải lên đã hết hạn hoặc quyền tải lên bị từ chối (HTTP 403).") from None
        raise UploadError(
            f"Không thể tải tệp lên S3 (HTTP {status_code}).",
            uncertain=status_code == 408 or status_code >= 500,
        ) from None
    except (URLError, TimeoutError, ConnectionError):
        raise UploadError("Không thể kết nối đến S3 hoặc quá thời gian tải lên.", uncertain=True) from None
    except ValueError:
        raise UploadError("URL tải lên không hợp lệ.") from None

    if status_code != 200:
        raise UploadError(f"Phản hồi tải lên không hợp lệ (HTTP {status_code}).", uncertain=True)
    return status_code


def transfer_file(access_token: str, path: Path, file_size: int, folder_id: str | None) -> None:
    file_name = path.name
    content_type, _ = mimetypes.guess_type(file_name)
    if content_type is None:
        content_type = "application/octet-stream"

    upload_response = request_upload(access_token, file_name, file_size, content_type, folder_id)
    print("Đã nhận URL tải lên từ MyCloud.")
    file_id = upload_response["fileId"]
    update_upload_status(access_token, file_id, "upload-started")
    try:
        upload_file(upload_response["uploadUrl"], path, content_type)
    except UploadError as error:
        if not error.uncertain:
            try:
                update_upload_status(access_token, file_id, "upload-failed")
            except SystemExit as state_error:
                print(state_error, file=sys.stderr)
            raise SystemExit(str(error)) from None

        # A lost PUT response can mean S3 stored the object successfully.
        print("Chưa nhận được xác nhận từ S3. Đang kiểm tra với MyCloud.")
        try:
            update_upload_status(access_token, file_id, "complete")
        except SystemExit as state_error:
            raise SystemExit(f"{error}\nChưa thể xác nhận kết quả tải tệp. {state_error}") from None
    else:
        update_upload_status(access_token, file_id, "complete")

    print(f"Tải tệp thành công: {file_name}")
