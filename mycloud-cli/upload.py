"""Command-line entry point for uploading a local file to MyCloud."""

import getpass
import sys
from pathlib import Path

from questionary import Choice, select

from mycloud_api import authenticate, list_files, list_folders
from transfer import transfer_file


def read_local_path() -> Path:
    if len(sys.argv) != 2:
        raise SystemExit(f"Cách dùng: python3 {sys.argv[0]} <đường-dẫn-tệp>")

    path = Path(sys.argv[1])
    while not path.is_file():
        if path.is_dir():
            print("Đường dẫn không hợp lệ")
        else:
            print("Đường dẫn không tồn tại")
        new_path = input("Nhập lại: ")
        if new_path == "exit":
            raise SystemExit(0)
        path = Path(new_path)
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
    path = read_local_path()
    file_size = path.stat().st_size
    print(path.name)
    print(file_size)

    access_token = login()
    folder_id = choose_destination(access_token)
    transfer_file(access_token, path, file_size, folder_id)


if __name__ == "__main__":
    main()
