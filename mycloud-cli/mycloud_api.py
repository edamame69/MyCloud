"""Authenticated HTTP calls to the MyCloud backend."""

import json
from http import HTTPStatus
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen


API_BASE_URL = "http://127.0.0.1:8080/api"


def authenticate(email: str, password: str) -> str | None:
    request = Request(
        f"{API_BASE_URL}/auth/login",
        data=json.dumps({"email": email, "password": password}).encode("utf-8"),
        headers={"Content-Type": "application/json"},
        method="POST",
    )
    try:
        with urlopen(request, timeout=5) as response:
            data = json.load(response)
    except HTTPError as error:
        status_code = error.code
        error.close()
        if status_code == 401:
            return None
        raise SystemExit(f"Đăng nhập thất bại (HTTP {status_code}).") from None
    except (URLError, TimeoutError):
        raise SystemExit("Không thể kết nối đến MyCloud.") from None
    except ValueError:
        raise SystemExit("Phản hồi đăng nhập của MyCloud không hợp lệ.") from None

    access_token = None
    if isinstance(data, dict):
        access_token = data.get("accessToken")
    if not isinstance(access_token, str) or access_token.strip() == "":
        raise SystemExit("Access Token không hợp lệ")
    return access_token


def get_listing(url: str, access_token: str, missing_folder_message: str) -> list:
    request = Request(
        url,
        headers={"Authorization": f"Bearer {access_token}"},
        method="GET",
    )
    try:
        with urlopen(request, timeout=5) as response:
            data = json.load(response)
    except HTTPError as error:
        status_code = error.code
        error.close()
        if status_code != 404:
            raise SystemExit(f"Đã có lỗi xảy ra (HTTP {status_code})") from None
        raise SystemExit(f"{missing_folder_message} (HTTP {status_code})") from None
    except (URLError, TimeoutError):
        raise SystemExit("Không thể kết nối đến MyCloud.") from None
    except ValueError:
        raise SystemExit("Phản hồi danh sách của MyCloud không hợp lệ.") from None
    if not isinstance(data, list):
        raise SystemExit("Phản hồi danh sách của MyCloud không hợp lệ.")
    return data


def list_folders(access_token: str, parent_id: str | None = None) -> list:
    url = f"{API_BASE_URL}/folders"
    if parent_id is not None:
        url += f"?parentId={parent_id}"
    return get_listing(url, access_token, "Không tìm thấy thư mục cha")


def list_files(access_token: str, folder_id: str | None = None) -> list:
    url = f"{API_BASE_URL}/files"
    if folder_id is not None:
        url += f"?folderId={folder_id}"
    files = get_listing(url, access_token, "Không tìm thấy thư mục hiện tại")
    for file in files:
        if not isinstance(file, dict) or not isinstance(file.get("name"), str):
            raise SystemExit("Phản hồi danh sách tệp của MyCloud không hợp lệ.")
    return files


def request_upload(
    access_token: str,
    file_name: str,
    file_size: int,
    content_type: str,
    folder_id: str | None,
) -> dict:
    payload = {
        "name": file_name,
        "sizeBytes": file_size,
        "contentType": content_type,
        "folderId": folder_id,
    }
    request = Request(
        f"{API_BASE_URL}/files/upload-request",
        data=json.dumps(payload).encode("utf-8"),
        headers={
            "Content-Type": "application/json",
            "Authorization": f"Bearer {access_token}",
        },
        method="POST",
    )
    try:
        with urlopen(request, timeout=5) as response:
            data = json.load(response)
    except HTTPError as error:
        status_code = error.code
        error.close()
        if status_code == 500:
            raise SystemExit(f"Không thể tạo url tải lên (HTTP {status_code})")
        if status_code == 401:
            raise SystemExit(f"Phiên đăng nhập hiện tại đã hết (HTTP {status_code})")
        if status_code == 409:
            raise SystemExit(f"Tên tệp bị trùng (HTTP {status_code})")
        raise SystemExit("Đã có lỗi xảy ra")
    except (URLError, TimeoutError):
        raise SystemExit("Không thể kết nối đến MyCloud.") from None
    except ValueError:
        raise SystemExit("Kiểu dữ liệu truyền vào không hợp lệ, vui lòng kiểm tra lại ") from None
    if not isinstance(data, dict):
        raise SystemExit("Phản hồi không hợp lệ")
    if not isinstance(data.get("fileId"), str) or data.get("fileId").strip() == "":
        raise SystemExit("File ID không hợp lệ")
    if not isinstance(data.get("uploadUrl"), str) or data.get("uploadUrl").strip() == "":
        raise SystemExit("Upload Url không hợp lệ")
    return data


def update_upload_status(access_token: str, file_id: str, action: str) -> None:
    request = Request(
        f"{API_BASE_URL}/files/{file_id}/{action}",
        headers={"Authorization": f"Bearer {access_token}"},
        method="POST",
    )
    try:
        with urlopen(request, timeout=15) as response:
            status_code = response.status
    except HTTPError as error:
        status_code = error.code
        error.close()
        if status_code == 401:
            raise SystemExit("Phiên đăng nhập hiện tại đã hết (HTTP 401).") from None
        raise SystemExit(f"Không thể cập nhật trạng thái tải tệp ({action}, HTTP {status_code}).") from None
    except (URLError, TimeoutError, ConnectionError):
        raise SystemExit(f"Không thể kết nối đến MyCloud để cập nhật trạng thái ({action}).") from None
    if status_code != 204:
        raise SystemExit(f"Phản hồi cập nhật trạng thái không hợp lệ (HTTP {status_code}).")

def create_folder(access_token: str, name: str, parent_id: str | None):
    request = Request(
        f"{API_BASE_URL}/folders",
        headers={"Authorization": f"Bearer {access_token}",
                 "Content-Type": "application/json"},
        data=json.dumps({"name": name, "parentId": parent_id}).encode("utf-8"),
        method="POST",
    )
    try:
        with urlopen(request, timeout=5) as response:
            data = json.load(response)
    except HTTPError as error:
        status_code = error.code
        error.close()
        if status_code == 500:
            raise SystemExit(f"Không thể tạo thư mục (HTTP {status_code})")
        elif status_code == 401:
            raise SystemExit(f"Phiên đăng nhập hiện tại đã hết (HTTP {status_code})")
        elif status_code == 409:
            raise SystemExit(f"Tên thư mục bị trùng (HTTP {status_code})")
        raise SystemExit("Đã có lỗi xảy ra")
    except (URLError, TimeoutError):
        raise SystemExit("Không thể kết nối đến MyCloud.") from None
    except ValueError:
        raise SystemExit("Kiểu dữ liệu truyền vào không hợp lệ, vui lòng kiểm tra lại ") from None
    if not isinstance(data, dict):
        raise SystemExit("Phản hồi không hợp lệ")
    if not isinstance(data.get("id"), str) or data.get("id").strip() == "":
        raise SystemExit("Folder Id không hợp lệ")
    if not isinstance(data.get("name"), str) or data.get("name").strip() == "":
        raise SystemExit("Tên tệp không hợp lệ")
    return data["id"]
