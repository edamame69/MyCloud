"""Authenticated HTTP calls to the MyCloud backend."""

import json
from http.client import HTTPException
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
        if status_code == 401:
            raise SystemExit("Phiên đã hết hiệu lực. Đăng nhập lại và chạy lại lệnh.") from None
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


class SyncError(Exception):
    def __init__(self, message: str, status: int | None = None):
        super().__init__(message)
        self.status = status

    @property
    def transient(self):
        return self.status in (408, 429, 500, 502, 503, 504)


def sync_request(access_token: str, route: str, payload: dict | None = None, method="POST"):
    """Call MyCloud only. Signed storage requests must never inherit the bearer."""
    request = Request(
        API_BASE_URL + route,
        headers={"Authorization": f"Bearer {access_token}", "Content-Type": "application/json"},
        data=json.dumps(payload).encode() if payload is not None else None,
        method=method,
    )
    try:
        with urlopen(request, timeout=15) as response:
            if response.status == 204:
                return None
            data = json.load(response)
            if response.status != 200 or not isinstance(data, dict):
                raise SyncError("Phản hồi MyCloud không hợp lệ.")
            return data
    except HTTPError as error:
        error.close()
        if error.code == 401:
            raise SyncError("Phiên đã hết hiệu lực, vui lòng đăng nhập lại.", 401) from None
        raise SyncError(f"MyCloud trả về HTTP {error.code}.", error.code) from None
    except (OSError, HTTPException):
        raise SyncError("Kết nối MyCloud bị gián đoạn.", 503) from None
    except ValueError:
        raise SyncError("Phản hồi MyCloud không hợp lệ.") from None
