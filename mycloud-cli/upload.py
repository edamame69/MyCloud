"""Command-line entry point for uploading a local file or directory to MyCloud."""

import argparse
import getpass
import sqlite3
import sys
from pathlib import Path

from questionary import Choice, select

from mycloud_api import SyncError, authenticate, list_files, list_folders
from transfer import transfer_file, transfer_directory


def read_local_path(raw: str) -> Path:
    if not raw.strip():
        raise SystemExit("Đường dẫn không hợp lệ")
    path = Path(raw).expanduser().absolute()
    while (
        not path.name
        or path.is_symlink()
        or path.name.startswith(".")
        or (not path.is_file() and not path.is_dir())
    ):
        print("Đường dẫn không hợp lệ" if path.exists() else "Đường dẫn không tồn tại")
        new_path = input("Nhập lại: ")
        if new_path.strip() == "":
            continue
        if new_path == "exit":
            raise SystemExit(0)
        path = Path(new_path).expanduser().absolute()
    return path


def login() -> str:
    while True:
        email = input("Email: ")
        password = getpass.getpass("Password: ")
        access_token = authenticate(email, password)
        if access_token is None:
            print("Email hoặc mật khẩu không hợp lệ")
            continue
        print("Đăng nhập thành công")
        return access_token


def choose_destination(access_token: str) -> str | None:
    current_folder_id = None
    parent_ids = []

    # Xử lý từng bước một, từ những gì xuất hiện ở màn hình trước sau đó mới xử lý đến thao tác.
    # Chú ý chia các trường hợp thao tác khác nhau.
    while True:
        choices = []
        folders = list_folders(access_token, current_folder_id)
        files = list_files(access_token, current_folder_id)
        if files:
            print("Tệp trong thư mục này")
            for file in files:
                print(f"  - {file['name']}")
        else:
            print("Thư mục này chưa có tệp.")

        for folder in folders:
            choice = Choice(title=folder["name"], value=folder["id"])
            choices.append(choice)
        choices.append(Choice(title="Tải vào đây", value="confirm"))
        if parent_ids:
            choices.append(Choice(title="Quay lại", value="back"))

        menu = select("Chọn thư mục đích", choices=choices, default="confirm")
        selected = menu.ask()
        if selected is None:
            raise SystemExit(0)
        elif selected == "back":
            current_folder_id = parent_ids.pop()
        elif selected == "confirm":
            return current_folder_id
        else:
            parent_ids.append(current_folder_id)
            current_folder_id = selected


def main():
    parser = argparse.ArgumentParser(description="Đồng bộ một tệp hoặc thư mục lên MyCloud.")
    parser.add_argument("path", help="Đường dẫn trên máy")
    parser.add_argument("--workers", type=int, default=4, metavar="N",
                        help="Số tệp tải đồng thời, 1–32 (mặc định 4)")
    args = parser.parse_args()
    if not 1 <= args.workers <= 32:
        parser.error("--workers phải từ 1 đến 32")
    path = read_local_path(args.path)
    token = login()
    folder_id = choose_destination(token)
    try:
        if path.is_dir():
            report = transfer_directory(path, token, folder_id, workers=args.workers)
        else:
            report = transfer_file(token, path, folder_id)
    except (OSError, sqlite3.Error, SyncError) as error:
        raise SystemExit(str(error)) from None
    report.display()
    if report.errors or report.conflicts:
        raise SystemExit(1)


if __name__ == "__main__":
    main()
